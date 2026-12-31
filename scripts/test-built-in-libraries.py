"""Compile the shipped Android project templates using the canonical host compiler."""
import ctypes
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build/canonical"
SDK = BUILD / "assets/nopen-sdk"
TEMPLATES = ROOT / "app/src/main/java/studio/nopen/editor/project/ProjectTemplates.kt"
NATIVE = ROOT / "shared/build/native-host/test-built-in-document"


def main():
    compiler = ctypes.CDLL(str(BUILD / "publish/linux-x64/libnopen_compiler.so")).nopen_android_compile
    compiler.argtypes = [ctypes.c_char_p]
    compiler.restype = ctypes.c_int
    template_source = TEMPLATES.read_text()
    for name, button, label, libraries in (
        ("Arayüz Pencere", "Başlat", "Başlatıldı", ["arayüz"]),
        ("Mobil Arayüz ve Bildirim", "Bildirim gönder", "Bildirim gönderildi", ["arayüz", "bildirim"]),
    ):
        match = re.search(r', "' + re.escape(name) + r'", """\n(.*?)\n    """', template_source, re.S)
        assert match, name
        with tempfile.TemporaryDirectory(dir=BUILD) as directory:
            project = Path(directory)
            (project / "src").mkdir()
            (project / "src/main.ns").write_text(match[1].strip() + "\n")
            (project / "libs").mkdir()
            shutil.copytree(SDK, project / "nopen-sdk")
            files = [f"libs/{module}.nbl" for module in libraries]
            for module, target in zip(libraries, files):
                shutil.copy(SDK / f"{module}.nbl", project / target)
            (project / "nopen.project.json").write_text(json.dumps({
                "name": name,
                "entry": "src/main.ns",
                "strict": True,
                "dependencies": files,
            }))
            result = compiler(bytes(project))
            diagnostic = (project / "diagnostics.txt").read_text()
            assert result == 0 and not diagnostic.strip(), diagnostic
            app = project / "build" / (project / "result.txt").read_text(encoding="utf-8-sig")
            subprocess.run([NATIVE, app, button, label, *[project / path for path in files]], check=True)
            print(f"BUILT_IN_E2E PASS {name} strict=0 hata / 0 uyarı C11=PASS", flush=True)


if __name__ == "__main__":
    main()
