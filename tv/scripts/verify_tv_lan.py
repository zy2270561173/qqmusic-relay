#!/usr/bin/env python3
"""从 PC 侧验证电视的局域网协议（与手机 App 使用同一套接口）。

用法:
    python scripts/verify_tv_lan.py 192.168.1.20
不传 IP 时只做 UDP 广播发现。
"""
import json
import socket
import sys
import urllib.request

# 让中文输出在 Windows 控制台正常显示
if sys.platform == "win32":
    try:
        import ctypes

        ctypes.windll.kernel32.SetConsoleOutputCP(65001)
    except Exception:
        pass
try:
    sys.stdout.reconfigure(encoding="utf-8")
except Exception:
    pass

DISCOVERY_PORT = 31889
HTTP_PORT = 31890
MAGIC = b"YUNYIN_DISCOVERY_V1"


def discover(timeout=2.0):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    sock.settimeout(0.4)
    sock.bind(("", 0))
    found = {}
    for _ in range(4):
        try:
            sock.sendto(MAGIC, ("255.255.255.255", DISCOVERY_PORT))
        except OSError:
            pass
        end = timeout
        while end > 0:
            try:
                data, addr = sock.recvfrom(4096)
            except socket.timeout:
                break
            try:
                info = json.loads(data.decode("utf-8"))
            except Exception:
                continue
            if info.get("service") == "yunyin":
                found[addr[0]] = info
            end -= 0.4
    sock.close()
    return found


def http(ip, path, method="GET", payload=None):
    url = f"http://{ip}:{HTTP_PORT}{path}"
    data = None
    headers = {}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=8) as resp:
        body = resp.read().decode("utf-8", "replace")
        return resp.status, body


def main():
    ip = sys.argv[1] if len(sys.argv) > 1 else None

    print("== UDP 发现 (31889) ==")
    for addr, info in discover().items():
        kind = info.get("type", "pc")
        print(f"  {addr}: type={kind} port={info.get('port')} name={info.get('name')}")
    if not ip:
        print("\n未指定电视 IP，跳过 HTTP 自检。")
        return

    print(f"\n== HTTP 接口 http://{ip}:{HTTP_PORT} ==")
    for path in ("/api/info", "/api/status", "/api/queue"):
        try:
            status, body = http(ip, path)
            print(f"  GET {path} -> {status}")
            print("   ", body[:300])
        except Exception as exc:
            print(f"  GET {path} -> 失败: {exc}")
            return

    print("\n== 搜索 ==")
    try:
        status, body = http(ip, "/api/search?keywords=%E6%99%B4%E5%A4%A9&limit=3")
        print(f"  GET /api/search -> {status}: {body[:400]}")
    except Exception as exc:
        print(f"  搜索失败: {exc}")

    print("\n== 点歌（priority=next, requester=adb-test）==")
    payload = {
        "songs": [{"name": "晴天", "artist": "周杰伦", "mid": "0027oMO61wWi55", "duration": 269}],
        "priority": "next",
        "requester": "adb-test",
    }
    try:
        status, body = http(ip, "/api/request", "POST", payload)
        print(f"  POST /api/request -> {status}: {body}")
    except Exception as exc:
        print(f"  点歌失败: {exc}")

    print("\n== 队列复核 ==")
    try:
        status, body = http(ip, "/api/queue")
        data = json.loads(body)
        print(f"  current={data.get('currentSong', {}).get('name') if data.get('currentSong') else None} "
              f"count={len(data.get('queue', []))}")
        for i, item in enumerate(data.get("queue", [])[:5]):
            print(f"   {i + 1}. {item.get('name')} - {item.get('artist')} (requester={item.get('requester')})")
    except Exception as exc:
        print(f"  查询失败: {exc}")


if __name__ == "__main__":
    main()
