import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from carry_credentials import FILES, PREFIX, carry


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.old = Path(directory.name) / "old.jar"
        self.new = Path(directory.name) / "new.jar"
        with ZipFile(self.new, "w") as jar:
            jar.writestr("app.class", b"new")

    def test_only_login_files_are_carried(self):
        with ZipFile(self.old, "w") as jar:
            for name in FILES:
                jar.writestr(PREFIX + name, name.encode())
            jar.writestr(PREFIX + "other", b"private")
        carry(self.old, self.new)
        with ZipFile(self.new) as jar:
            self.assertEqual(jar.read("app.class"), b"new")
            self.assertNotIn(PREFIX + "other", jar.namelist())
            for name in FILES:
                self.assertEqual(jar.read(PREFIX + name), name.encode())
        with self.assertRaises(ValueError):
            carry(self.old, self.new)

    def test_missing_resource_stops_before_writing(self):
        with ZipFile(self.old, "w") as jar:
            jar.writestr(PREFIX + FILES[0], b"partial")
        with self.assertRaises(KeyError):
            carry(self.old, self.new)
        with ZipFile(self.new) as jar:
            self.assertEqual(jar.namelist(), ["app.class"])


if __name__ == "__main__":
    unittest.main()
