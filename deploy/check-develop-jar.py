"""Check the actual artifact, including migrations, before sending it to the host."""
from hashlib import sha256
from pathlib import Path
import sys
from zipfile import ZipFile

with ZipFile(sys.argv[1]) as jar:
    names = jar.namelist()
    if any('/credentials/' in name or name.endswith('.p8') or '/.env' in name for name in names):
        sys.exit("Unexpected credentials in develop JAR")
    root = 'BOOT-INF/classes/'
    if root + 'application-develop.yml' not in names:
        sys.exit("Missing develop configuration")
    files = sorted(name for name in names if name.startswith(root + 'db/migration/') and not name.endswith('/'))
    manifest = ''.join(f'{sha256(jar.read(name)).hexdigest()}  {name[len(root):]}\n' for name in files)
    if manifest != Path(__file__).with_name('develop-migrations.sha256').read_text():
        sys.exit('Migrations differ from the reviewed migration manifest')
