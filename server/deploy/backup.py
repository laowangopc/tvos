#!/usr/bin/env python3
"""每天备份一次数据库（由 install.sh 配置的定时任务调用），保留最近 14 份。

用 SQLite 自己的在线备份，服务不用停。备份放在 /opt/jianzhuomian/data/backup/。
注意：备份和数据库在同一块硬盘上，只能防"数据被误删、损坏"，防不了"硬盘坏了"。
建议同时在云服务器控制台开启每天自动快照。
"""
import sqlite3
import sys
import time
from pathlib import Path

db = Path(sys.argv[1] if len(sys.argv) > 1 else "/opt/jianzhuomian/data/tvos.db")
keep = 14
if not db.exists():
    sys.exit(0)
out_dir = db.parent / "backup"
out_dir.mkdir(exist_ok=True)
out = out_dir / f"tvos-{time.strftime('%Y%m%d')}.db"
src = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
dst = sqlite3.connect(out)
with dst:
    src.backup(dst)
src.close()
dst.close()
for old in sorted(out_dir.glob("tvos-*.db"))[:-keep]:
    old.unlink()
