"""Keep the three existing login resources on the deployment host."""
import sys
from zipfile import ZipFile

PREFIX = "BOOT-INF/classes/credentials/"
FILES = ("AppleCredential.json", "AppleOAuthPrivateKey.p8", "GoogleCredential.json")


def carry(active, candidate):
    with ZipFile(active) as source, ZipFile(candidate, "a") as target:
        if any(path.startswith(PREFIX) for path in target.namelist()):
            raise ValueError("Candidate already contains credentials")
        resources = {PREFIX + name: source.read(PREFIX + name) for name in FILES}
        if not all(resources.values()):
            raise ValueError("Empty login resource")
        target.writestr(PREFIX, b"")
        for path, data in resources.items():
            target.writestr(path, data)


if __name__ == "__main__":
    carry(*sys.argv[1:])
