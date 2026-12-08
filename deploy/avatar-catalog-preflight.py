#!/usr/bin/env python3
import os
import re
import shutil
import subprocess
import sys
import zlib
from collections import Counter
from pathlib import Path

MIGRATIONS = Path(sys.argv[1])
BASE = "1.11.0"

def require(ok, message):
    if not ok:
        print(f"Blocked: {message}", flush=True)
        raise SystemExit(1)


def version_key(version):
    return tuple(map(int, version.split(".")))


def site_database():
    values = dict(
        re.findall(r"^(DB_HOST|DB_USER|DB_PASSWORD)=(.*)$", Path("/home/taeho/app/.env").read_text(), re.M)
    )
    require(len(values) == 3 and all(values.values()), "database configuration unavailable")
    return values


def sql_client():
    for name in ("mariadb", "mysql"):
        path = shutil.which(name)
        if path:
            return [path]
    result = subprocess.run(
        ["docker", "image", "ls", "--format", "{{.Repository}}:{{.Tag}}"],
        text=True, capture_output=True,
    )
    require(result.returncode == 0, "Docker image inventory unavailable")
    images = [
        image for image in result.stdout.splitlines()
        if re.fullmatch(r"(?:docker.io/library/)?mariadb:[a-zA-Z0-9][a-zA-Z0-9_.-]*", image)
    ]
    require(images, "SQL client unavailable on host and in cached MariaDB images")
    image = images[0]
    dump = subprocess.run(
        ["docker", "run", "--rm", "--pull=never", "--network", "none",
         "--entrypoint", "mariadb-dump", image, "--version"],
        text=True, capture_output=True,
    )
    require(dump.returncode == 0, "SQL backup client unavailable in cached MariaDB image")
    print(f"Using cached MariaDB client image {image}")
    return [
        "docker", "run", "--rm", "--pull=never", "--network", "running-dev",
        "-i", "-e", "MYSQL_PWD", "--entrypoint", "mariadb", image,
    ]


def sql(client, values, statement):
    result = subprocess.run(
        [
            *client, "--batch", "--skip-column-names", "--connect-timeout=8",
            "-h", values["DB_HOST"], "-P", "3306", "-u", values["DB_USER"], "running",
        ],
        input=f"START TRANSACTION READ ONLY;\n{statement}\nROLLBACK;\n",
        text=True, capture_output=True,
        env={**os.environ, "MYSQL_PWD": values["DB_PASSWORD"]},
    )
    require(result.returncode == 0, "a read-only query or connection failed")
    return [tuple(line.split("\t")) for line in result.stdout.splitlines()]


def check_history(query):
    files = sorted(MIGRATIONS.glob("V*__*.sql"), key=lambda path: version_key(path.name[1:].split("__")[0]))
    expected = []
    for path in files:
        version = path.name[1:].split("__")[0]
        if version_key(version) > version_key(BASE):
            continue
        normalized = "".join(path.read_text(encoding="utf-8-sig").splitlines())
        checksum = zlib.crc32(normalized.encode("utf-8"))
        expected.append((version, path.name, str(checksum if checksum < 2**31 else checksum - 2**32), "1"))
    history = query(
        "SELECT version, script, checksum, success FROM flyway_schema_history "
        "WHERE type <> 'SCHEMA' ORDER BY installed_rank;"
    )
    print(f"Flyway rows={len(history)} expected={len(expected)} current={history[-1][0] if history else 'none'}")
    require(history == expected, "Flyway history/checksums differ from the repository baseline")


def check_catalog(query):
    approved = (MIGRATIONS / "V1.13.1__backfill_item_catalog.sql").read_text()
    expected = {
        (kind, key): int(number)
        for kind, key, number in re.findall(
            r"SELECT '(HAIR|CLOTH|PANT)'(?: AS type_name)?, '([A-Za-z0-9_]+)'(?: AS resource_name)?, (\d+)",
            approved.split("INSERT INTO", 1)[0],
        )
    }
    require(len(expected) == 56, "could not read the 56 approved item keys")
    types = query("SELECT name FROM item_type ORDER BY name;")
    require(types == [("CLOTH",), ("HAIR",), ("PANT",)], "item types differ from the approved catalog")
    require(query("SELECT code FROM language WHERE code IN ('ko','ja') ORDER BY code;") == [("ja",), ("ko",)], "ko/ja language rows are missing or duplicated")
    pending_fields = query(
        "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND "
        "((table_name='item' AND column_name IN ('is_free','catalog_no')) OR "
        "(table_name='item_type' AND column_name IN ('last_catalog_no','catalog_code')) OR "
        "table_name='item_translation');"
    )
    require(pending_fields == [("0",)], "unrecorded catalog schema changes already exist")
    rows = query("SELECT t.name, i.name, i.tier, i.point FROM item i INNER JOIN item_type t ON t.id=i.item_type_id ORDER BY i.id;")
    removed = [row for row in rows if row[:2] in {("CLOTH", "New_Cloth_04"), ("CLOTH", "New_Cloth_4")}]
    rows = [row for row in rows if row not in removed]
    require(len(removed) <= 1, "more than one matching removal target exists")
    refs = query("""
        SELECT
          (SELECT COUNT(*) FROM user_item u JOIN item i ON i.id=u.item_id
             JOIN item_type t ON t.id=i.item_type_id WHERE t.name='CLOTH' AND i.name IN ('New_Cloth_04','New_Cloth_4')),
          (SELECT COUNT(*) FROM avatar_user_item a JOIN user_item u ON u.id=a.user_item_id
             JOIN item i ON i.id=u.item_id JOIN item_type t ON t.id=i.item_type_id
             WHERE t.name='CLOTH' AND i.name IN ('New_Cloth_04','New_Cloth_4')),
          (SELECT COUNT(*) FROM user_point_history p JOIN item i ON i.id=p.item_id
             JOIN item_type t ON t.id=i.item_type_id WHERE t.name='CLOTH' AND i.name IN ('New_Cloth_04','New_Cloth_4'));
    """)
    foreign_keys = set(query(
        "SELECT TABLE_NAME,COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE "
        "WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_SCHEMA=DATABASE() "
        "AND REFERENCED_TABLE_NAME='item';"
    ))
    require(foreign_keys == {("user_item", "item_id"), ("user_point_history", "item_id")}, "unexpected foreign keys reference item")
    counts = Counter(row[0] for row in rows)
    prices = Counter(row[2:] for row in rows)
    print(f"Catalog item counts={dict(counts)} removal targets={len(removed)} references(user/equip/point)={refs[0]}")
    print(f"Catalog existing tier/price counts={dict(prices)}")
    require(refs == [("0", "0", "0")], "the deletion target is referenced")
    require(len(rows) == len(expected) and {row[:2] for row in rows} == set(expected), "catalog keys or counts differ from the approved 56")
    for kind in ("HAIR", "CLOTH", "PANT"):
        numbers = [expected[row[:2]] for row in rows if row[0] == kind]
        require(numbers == sorted(numbers), f"{kind} item ID order does not match the approved sequence")
    require(prices == Counter({("FREE", "0"): 18, ("COMMON", "1000"): 38}), "catalog tier or price counts differ")
def main():
    client = sql_client()
    if len(client) == 1:
        require(shutil.which("mariadb-dump") or shutil.which("mysqldump"), "SQL backup client unavailable")
    values = site_database()

    def query(statement):
        return sql(client, values, statement)

    check_history(query)
    check_catalog(query)
    print("Read-only checks passed. Ready for the gated backup stage.")


if __name__ == "__main__":
    main()
