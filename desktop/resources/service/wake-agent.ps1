# YunYin wake agent (PowerShell, independent background process)
# Reads the same relay account config as the desktop app, polls /api/wake/poll
# and starts YunYin.exe when the same account requests wake.
$ErrorActionPreference = 'Continue'
Remove-Item Env:ELECTRON_RUN_AS_NODE -ErrorAction SilentlyContinue
try { [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12 } catch { }

function Get-LogDir {
  $candidates = @(
    $env:YUNYIN_LOG_DIR,
    'D:\YunYinCache\logs',
    (Join-Path $env:LOCALAPPDATA 'YunYinCache\logs')
  )
  foreach ($dir in $candidates) {
    if (-not $dir) { continue }
    try {
      if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
      return $dir
    } catch { }
  }
  return $env:TEMP
}
$script:LogFile = Join-Path (Get-LogDir) 'wake-agent.log'
function Write-WakeLog([string]$Message) {
  try {
    $line = '[{0}] {1}' -f (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ'), $Message
    Add-Content -LiteralPath $script:LogFile -Value $line -Encoding UTF8 -ErrorAction SilentlyContinue
  } catch { }
}

function Read-WakeConfig {
  $path = if ($env:YUNYIN_CONFIG) { $env:YUNYIN_CONFIG } else { Join-Path $env:APPDATA 'yunyin-player\config.json' }
  try { return Get-Content -Raw -LiteralPath $path | ConvertFrom-Json } catch { return $null }
}

function Get-StrValue($obj, [string]$name) {
  if ($null -eq $obj) { return '' }
  $value = $obj.$name
  if ($null -eq $value) { return '' }
  return [string]$value
}

$script:WebSession = $null

function Login-Relay([string]$baseUrl, [string]$username, [string]$password) {
  $script:WebSession = $null
  if (-not $username -or -not $password) { return $false }
  try {
    $payload = @{ username = $username; password = $password } | ConvertTo-Json -Compress
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($payload)
    $ws = $null
    Invoke-WebRequest -UseBasicParsing -Uri ($baseUrl + '/api/login') -Method Post -ContentType 'application/json; charset=utf-8' -Body $bytes -TimeoutSec 10 -SessionVariable ws | Out-Null
    $script:WebSession = $ws
    Write-WakeLog "relay login ok ($username)"
    return $true
  } catch {
    Write-WakeLog ('login error: ' + $_.Exception.Message)
    return $false
  }
}

function Launch-Desktop {
  try {
    if ($env:LOCALAPPDATA) {
      $fallbackTemp = Join-Path $env:LOCALAPPDATA 'Temp'
      if (-not (Test-Path -LiteralPath $fallbackTemp)) { New-Item -ItemType Directory -Force -Path $fallbackTemp | Out-Null }
      if (-not $env:TEMP -or -not (Test-Path -LiteralPath $env:TEMP)) {
        $env:TEMP = $fallbackTemp
        $env:TMP = $fallbackTemp
      }
    }
  } catch { }
  $exe = $env:YUNYIN_APP_EXE
  if (-not $exe) {
    $root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
    $exe = Join-Path $root 'YunYin.exe'
  }
  if (Get-Process -Name 'YunYin' -ErrorAction SilentlyContinue) {
    Write-WakeLog 'wake ignored: desktop already running'
    return
  }
  if (-not (Test-Path -LiteralPath $exe)) {
    Write-WakeLog ('launch failed: missing ' + $exe)
    return
  }
  try {
    Write-WakeLog ('wake -> launch ' + $exe)
    Start-Process -FilePath $exe -WorkingDirectory (Split-Path -Parent $exe)
  } catch {
    Write-WakeLog ('launch failed: ' + $_.Exception.Message)
  }
}

Write-WakeLog 'wake agent started (powershell)'
$lastWarn = [DateTime]::MinValue
$lastAuthKey = ''
while ($true) {
  try {
    $cfg = Read-WakeConfig
    $set = if ($cfg) { $cfg.set } else { $null }
    $baseUrl = (Get-StrValue $set 'qqRelayUrl')
    if (-not $baseUrl) { $baseUrl = 'https://qqmr.muysky.cn' }
    $baseUrl = $baseUrl.TrimEnd('/')
    $token = Get-StrValue $set 'qqRelayToken'
    $username = Get-StrValue $set 'qqRelayUser'
    $password = Get-StrValue $set 'qqRelayPassword'
    $hasCredential = ($token.Length -ge 8) -or ($username -and $password)
    $authKey = $baseUrl + '|' + $username + '|' + $password + '|' + $token
    if ($authKey -ne $lastAuthKey) {
      $lastAuthKey = $authKey
      $script:WebSession = $null
      if ($hasCredential) { Write-WakeLog ('account changed -> ' + $(if ($username) { $username } else { 'token' })) }
    }
    if (-not $hasCredential) {
      $script:WebSession = $null
      if (((Get-Date) - $lastWarn).TotalMinutes -ge 10) {
        Write-WakeLog 'desktop account logged out, wait for desktop login'
        $lastWarn = Get-Date
      }
    } else {
      if (-not $script:WebSession -and $token.Length -lt 8) { Login-Relay $baseUrl $username $password }
      $headers = @{}
      if ($token.Length -ge 8) { $headers['X-API-Token'] = $token }
      if ($headers.ContainsKey('X-API-Token') -or $script:WebSession) {
        $params = @{
          Uri = ($baseUrl + '/api/wake/poll')
          Method = 'Get'
          UseBasicParsing = $true
          TimeoutSec = 10
          Headers = $headers
        }
        if ($script:WebSession -and $token.Length -lt 8) { $params['WebSession'] = $script:WebSession }
        try {
          $response = Invoke-RestMethod @params
          if ($response.data -and $response.data.wake) { Launch-Desktop }
        } catch {
          $script:WebSession = $null
          if (((Get-Date) - $lastWarn).TotalMinutes -ge 1) {
            Write-WakeLog ('poll error: ' + $_.Exception.Message)
            $lastWarn = Get-Date
          }
        }
      }
    }
  } catch {
    Write-WakeLog ('loop error: ' + $_.Exception.Message)
  }
  Start-Sleep -Seconds 5
}
