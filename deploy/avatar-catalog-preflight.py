#!/usr/bin/env python3
import gzip
import hashlib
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
            "--default-character-set=utf8mb4",
            "-h", values["DB_HOST"], "-P", "3306", "-u", values["DB_USER"], "running",
        ],
        input=f"START TRANSACTION READ ONLY;\n{statement}\nROLLBACK;\n",
        text=True, capture_output=True,
        env={**os.environ, "MYSQL_PWD": values["DB_PASSWORD"]},
    )
    require(result.returncode == 0, "a read-only query or connection failed")
    return [tuple(line.split("\t")) for line in result.stdout.splitlines()]


def check_history(query, target=BASE):
    files = sorted(MIGRATIONS.glob("V*__*.sql"), key=lambda path: version_key(path.name[1:].split("__")[0]))
    expected = []
    for path in files:
        version = path.name[1:].split("__")[0]
        if version_key(version) > version_key(target):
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


def expected_items():
    approved = (MIGRATIONS / "V1.13.1__backfill_item_catalog.sql").read_text()
    expected = {
        (kind, key): int(number)
        for kind, key, number in re.findall(
            r"SELECT '(HAIR|CLOTH|PANT)'(?: AS type_name)?, '([A-Za-z0-9_]+)'(?: AS resource_name)?, (\d+)",
            approved.split("INSERT INTO", 1)[0],
        )
    }
    require(len(expected) == 56, "could not read the 56 approved item keys")
    return expected


def expected_free_keys():
    statement = (MIGRATIONS / "V1.2.0__add_item_tier_metadata.sql").read_text()
    match = re.search(r"WHERE name IN \((.*?)\);", statement, flags=re.S)
    require(match, "could not locate the original free item list")
    keys = set(re.findall(r"'([A-Za-z0-9_]+)'", match[1]))
    require(len(keys) == 18, "could not read the 18 approved free items")
    return keys


def check_catalog(query):
    expected = expected_items()
    expected_free = expected_free_keys()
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
    for _, key, tier, price in rows:
        expected_value = ("FREE", "0") if key in expected_free else ("COMMON", "1000")
        require((tier, price) == expected_value, "an item's original free designation or price differs")


def original_fields(query):
    return query("""
        SELECT i.id, i.item_type_id, i.name, i.file_path, i.unity_file_path, i.created_datetime,
               i.point, i.is_active, i.is_default
        FROM item i INNER JOIN item_type t ON t.id=i.item_type_id
        WHERE NOT (t.name='CLOTH' AND i.name IN ('New_Cloth_04','New_Cloth_4'))
        ORDER BY i.id;
    """)


def check_backfill(query, original):
    require(original_fields(query) == original, "an original item field changed")
    require(query("SELECT COUNT(*) FROM item;") == [("56",)], "item count after backfill differs")
    expected_free = expected_free_keys()
    expected = {
        (kind, key, str(number), "1" if key in expected_free else "0", "COMMON")
        for (kind, key), number in expected_items().items()
    }
    rows = query("SELECT t.name,i.name,i.catalog_no,i.is_free,i.tier FROM item i JOIN item_type t ON t.id=i.item_type_id;")
    require(len(rows) == len(expected) and set(rows) == expected, "number/free/tier differs from the approved backfill")
    require(
        query("SELECT name,catalog_code,last_catalog_no FROM item_type ORDER BY name;")
        == [("CLOTH", "CL", "13"), ("HAIR", "HR", "32"), ("PANT", "PT", "12")],
        "catalog codes or counters differ",
    )
    statement = (MIGRATIONS / "V1.13.1__backfill_item_catalog.sql").read_text()
    translated = {
        (kind, key, language, name, "NULL")
        for kind, key, ko, ja in re.findall(
            r"SELECT '(HAIR|CLOTH|PANT)'(?: AS type_name)?, '([A-Za-z0-9_]+)'(?: AS resource_name)?, \d+(?: AS seq_no)?, '([^']+)'(?: AS ko_name)?, '([^']+)'(?: AS ja_name)?",
            statement.split("INSERT INTO", 1)[1],
        )
        for language, name in (("ko", ko), ("ja", ja))
    }
    labels = query("""
        SELECT t.name,i.name,l.code,x.display_name,x.description
        FROM item_translation x
        JOIN item i ON i.id=x.item_id
        JOIN item_type t ON t.id=i.item_type_id
        JOIN language l ON l.id=x.language_id;
    """)
    require(len(translated) == len(labels) == 112 and set(labels) == translated, "translated names, languages, or descriptions differ")
    print("Verified 56 unchanged item originals, catalog numbers, 18 free items, CL4 gap and 112 exact ko/ja names.", flush=True)


def backup_database(client, values):
    if len(client) == 1:
        dump = [shutil.which("mariadb-dump") or shutil.which("mysqldump")]
    else:
        dump = [*client[:-2], "mariadb-dump", client[-1]]
    backup_dir = Path("/home/taeho/avatar-catalog-backups")
    backup_dir.mkdir(mode=0o700, exist_ok=True)
    path = backup_dir / f"running-before-avatar-catalog-{os.environ['CATALOG_RUN_ID']}.sql.gz"
    with path.open("xb") as output:
        with gzip.GzipFile(fileobj=output, mode="wb") as compressed:
            with subprocess.Popen(
                [
                    *dump, "--single-transaction", "--quick", "--routines", "--events", "--triggers",
                    "-h", values["DB_HOST"], "-P", "3306", "-u", values["DB_USER"], "running",
                ],
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                env={**os.environ, "MYSQL_PWD": values["DB_PASSWORD"]},
            ) as process:
                shutil.copyfileobj(process.stdout, compressed)
                require(process.wait() == 0, "database backup failed")
    require(path.stat().st_size > 4096, "backup appears incomplete")
    require(subprocess.run(["gzip", "-t", str(path)]).returncode == 0, "backup integrity check failed")
    sha256 = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            sha256.update(block)
    print(f"Server-side DB backup verified: {path} bytes={path.stat().st_size} SHA256={sha256.hexdigest()}", flush=True)


def migrate(values, prior, target):
    color = subprocess.run(
        ["curl", "-kfsS", "--max-time", "10", "https://127.0.0.1:12643/active-type"],
        text=True, capture_output=True,
    )
    require(color.returncode == 0 and color.stdout.strip() in ("blue", "green"), "cannot verify active backend color")
    image = subprocess.run(
        ["docker", "inspect", "--type=container", "--format", "{{.Image}}", f"running_back_{color.stdout.strip()}"],
        text=True, capture_output=True,
    )
    require(image.returncode == 0 and re.fullmatch(r"sha256:[0-9a-f]{64}", image.stdout.strip()), "cannot identify the running Java image")
    release = MIGRATIONS.parent
    result = subprocess.run(
        [
            "docker", "run", "--rm", "--pull=never", "--network", "running-dev",
            "-e", "DB_HOST", "-e", "DB_USER", "-e", "DB_PASSWORD",
            "-v", f"{release}:/catalog-release:ro", "--entrypoint", "java", image.stdout.strip(),
            "-cp", "/catalog-release/lib/*:/catalog-release/lib", "AvatarCatalogMigration", prior, target,
        ],
        text=True, capture_output=True,
        env={**os.environ, **values},
    )
    if result.returncode != 0:
        last = next((line for line in reversed(result.stdout.splitlines()) if line.startswith("Flyway stage=")), "")
        print(f"Flyway target {target} failed. {last}", flush=True)
        return False
    print(f"Flyway {prior} -> {target}: one applied and validate passed.", flush=True)
    return True


def main():
    client = sql_client()
    if len(client) == 1:
        require(shutil.which("mariadb-dump") or shutil.which("mysqldump"), "SQL backup client unavailable")
    values = site_database()

    def query(statement):
        return sql(client, values, statement)

    check_history(query)
    check_catalog(query)
    if os.environ.get("CATALOG_PHASE") != "apply":
        print("Read-only checks passed. Ready for the gated backup stage.")
        return

    require(re.fullmatch(r"\d+", os.environ.get("CATALOG_RUN_ID", "")), "workflow run ID unavailable")
    os.umask(0o077)
    original = original_fields(query)
    backup_database(client, values)
    check_history(query)
    check_catalog(query)
    require(original_fields(query) == original, "catalog changed while backing up")
    prior = BASE
    for target in ("1.12.0", "1.13.0", "1.13.1", "1.13.2"):
        if not migrate(values, prior, target):
            current = query("SELECT version,success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;")
            print(f"Latest recorded migration after failure: {current}", flush=True)
            require(False, "migration stopped; inspect state and retain backup")
        check_history(query, target)
        require(original_fields(query) == original, "an original field changed")
        removal_count = query(
            "SELECT COUNT(*) FROM item i JOIN item_type t ON t.id=i.item_type_id "
            "WHERE t.name='CLOTH' AND i.name IN ('New_Cloth_04','New_Cloth_4');"
        )
        require(removal_count == [("0",)], "deletion target remains")
        if target in ("1.13.1", "1.13.2"):
            check_backfill(query, original)
        prior = target
    required = query("""
        SELECT table_name,column_name,is_nullable FROM information_schema.columns
        WHERE table_schema=DATABASE() AND
          ((table_name='item' AND column_name IN ('catalog_no','is_free','tier')) OR
           (table_name='item_type' AND column_name='catalog_code'));
    """)
    require(set(required) == {
        ("item", "catalog_no", "NO"), ("item", "is_free", "NO"),
        ("item", "tier", "NO"), ("item_type", "catalog_code", "NO"),
    }, "final required-column constraints differ")
    require(query("""
        SELECT COUNT(*) FROM information_schema.table_constraints
        WHERE table_schema=DATABASE() AND table_name='item'
          AND constraint_name='ck__item__tier' AND constraint_type='CHECK';
    """) == [("1",)], "final tier check is absent")
    print("Avatar catalog migrations complete.", flush=True)


if __name__ == "__main__":
    main()
