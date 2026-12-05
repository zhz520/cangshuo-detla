import hashlib
import io
from pathlib import Path
import tarfile
import tempfile
import unittest

import release_transfer as rt


class TransferTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.source = self.root / "source.tar"
        self.recipe = self.root / "recipe"
        self.out = self.root / "restored.tar"
        with tarfile.open(self.source, "w") as tar:
            for name in sorted(rt.NAMES | {"pins.json"}):
                payload = name.encode() * 47
                (self.root / name).write_bytes(payload)
                info = tarfile.TarInfo(name)
                info.size = len(payload)
                tar.addfile(info, io.BytesIO(payload))
        self.expected = rt.digest(self.source)
        self.pin = rt.pack(self.source, self.recipe, self.expected)["recipeSha256"]

    def restore(self):
        rt.restore(self.recipe, self.root, self.out, self.expected, self.pin)

    def test_roundtrip_and_refuse_overwrite(self):
        self.restore()
        self.assertEqual(self.source.read_bytes(), self.out.read_bytes())
        with self.assertRaises(FileExistsError):
            self.restore()

    def test_mismatched_seed_leaves_no_product(self):
        seed = self.root / "candidate.jar"
        seed.write_bytes(bytes(seed.stat().st_size))
        with self.assertRaisesRegex(ValueError, "seed digest"):
            self.restore()
        self.assertFalse(self.out.exists())

    def test_bad_archive_or_recipe_identity(self):
        self.expected = "0" * 64
        with self.assertRaisesRegex(ValueError, "approved TAR"):
            self.restore()
        self.assertFalse(self.out.exists())
        self.pin = "0" * 64
        with self.assertRaisesRegex(ValueError, "independent"):
            self.restore()
        self.assertFalse(self.out.exists())

    def test_traversal_even_with_matching_recipe_digest(self):
        raw = self.recipe.read_bytes().replace(b"previous.jar", b"../other.jar")
        self.recipe.write_bytes(raw)
        self.pin = hashlib.sha256(raw).hexdigest()
        with self.assertRaisesRegex(ValueError, "seed name"):
            self.restore()
        self.assertFalse(self.out.exists())
