import gzip
import hashlib
import json
from pathlib import Path
import tarfile
import tempfile
import unittest

import image_layer_transfer as transfer


class LayerTransferTest(unittest.TestCase):
    def test_reuse_across_compression_and_reject_wrong_parent(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)

            def fixture(path, tag, raw, compress):
                ids = ["sha256:" + hashlib.sha256(b).hexdigest() for b in raw]
                cfg = json.dumps({"rootfs": {"diff_ids": ids}}).encode()
                with tarfile.open(path, "w") as t:
                    transfer.add(t, "config.json", cfg)
                    layers = []
                    for i, b in enumerate(raw):
                        layers.append(str(i))
                        transfer.add(t, str(i), gzip.compress(b) if compress else b)
                    transfer.add(t, "manifest.json", json.dumps([dict(Config="config.json",
                                 RepoTags=[tag], Layers=layers)]).encode())
                return {tag: "sha256:" + hashlib.sha256(cfg).hexdigest()}

            old = fixture(d/"a", "demo:old", [b"common"], False)
            new = fixture(d/"b", "demo:new", [b"common", b"new"], True)
            pins = dict(old=old, new=new)
            meta = transfer.pack(d/"b", d/"a", pins, d/"delta")
            self.assertEqual(meta["newLayers"], 1)
            result = transfer.restore(d/"delta", d/"a", pins, meta["sha256"], d/"out", d)
            self.assertEqual(result["verifiedLayers"], 2)
            with tarfile.open(d/"out") as t:
                images, _ = transfer.catalog(t)
                transfer.identities(images, new)
            fixture(d/"wrong", "demo:old", [b"other"], False)
            with self.assertRaisesRegex(ValueError, "pins differ"):
                transfer.restore(d/"delta", d/"wrong", pins, meta["sha256"], d/"bad", d)
            self.assertFalse((d/"bad").exists())
