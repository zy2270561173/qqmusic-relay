"""一键构建两套前端（需要 Node 与 npm）。"""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NPM = "npm.cmd" if os.name == "nt" else "npm"


def run(args: list[str], cwd: Path) -> None:
    print(f"\n> {' '.join(args)}  ({cwd})")
    subprocess.run(args, cwd=str(cwd), check=True)


def main() -> int:
    npm = shutil.which(NPM) or shutil.which("npm")
    if not npm:
        print("找不到 npm，请先安装 Node.js 18+")
        return 1
    for name, output in (("admin-ui", ROOT / "admin-ui" / "dist"), ("frontend", ROOT / "frontend" / "dist")):
        project = ROOT / name
        if not (project / "package.json").exists():
            print(f"跳过 {name}：没有 package.json")
            continue
        if not (project / "node_modules").exists():
            run([npm, "install", "--no-audit", "--no-fund"], project)
        run([npm, "run", "build"], project)
        print(f"✓ {name} -> {output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
