"""Generate the optional Android provider independently of the sealed NopenOS SDK."""

import sys
from pathlib import Path
from struct import pack

output = Path(sys.argv[1])
output.mkdir(parents=True, exist_ok=True)
provider = b"nopen.android"
verbs = [
    ("bildirim gönder", "post_notification", (5, 5, 5, 5, 1, 1)),
    ("bildirim temizle", "clear_notification", (5,)),
    ("özel oku", "read_private", (5,)),
    ("özel yaz", "write_private", (5, 5)),
]
body = bytearray(provider)
for name, _, args in verbs:
    data = name.encode()
    body += pack("<I", len(data)) + data + pack("<III", len(args), 0, 8)
    for kind in args:
        body += pack("<IIII", kind, 2, 0, 0)
manifest = pack("<4sIII", b"NPM2", 16 + len(body), len(provider), len(verbs)) + body
(output / "nopen.android.npm2").write_bytes(manifest)
rows = [", ".join(f"0x{byte:02x}" for byte in manifest[i:i + 12]) for i in range(0, len(manifest), 12)]
exports = [f"    {{sizeof(np_export_v1), {i}, {callback}}}," for i, (_, callback, _) in enumerate(verbs)]
(output / "android_host_manifest.h").write_text("\n".join([
    "static const uint8_t android_manifest[] = {", *(f"    {row}," for row in rows), "};",
    "static const np_export_v1 android_exports[] = {", *exports, "};", "",
]), encoding="ascii")
