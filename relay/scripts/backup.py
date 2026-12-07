"""备份 SQLite 数据库：data/backups/relay-YYYYmmdd-HHMMSS.db，默认保留最近 10 份。

用法：
    python scripts/backup.py            # 备份一次
    python scripts/backup.py --keep 20  # 自定义保留份数
"""

from __future__ import annotations

import argparse
import sqlite3
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATA_DIR = ROOT / "data"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-dir", default=str(DATA_DIR))
    parser.add_argument("--keep", type=int, default=10)
    args = parser.parse_args()

    data_dir = Path(args.data_dir)
    source = data_dir / "relay.db"
    if not source.exists():
        print(f"找不到数据库：{source}")
        return 1

    backup_dir = data_dir / "backups"
    backup_dir.mkdir(parents=True, exist_ok=True)
    target = backup_dir / f"relay-{time.strftime('%Y%m%d-%H%M%S')}.db"

    src = sqlite3.connect(str(source))
    dst = sqlite3.connect(str(target))
    try:
        with dst:
            src.backup(dst)
    finally:
        src.close()
        dst.close()

    files = sorted(backup_dir.glob("relay-*.db"), key=lambda item: item.stat().st_mtime)
    for old in files[: max(len(files) - args.keep, 0)]:
        old.unlink(missing_ok=True)

    print(f"已备份 -> {target}（{target.stat().st_size} bytes）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
