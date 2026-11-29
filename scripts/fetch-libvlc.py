"""Download and verify the release's LibVLC AAR before building."""

from hashlib import sha256
from pathlib import Path
from urllib.request import urlopen
from shutil import copyfileobj

COMMIT = "174061bccd677d9faea42313a2bd6358eb865931"
SHA256 = "ab7c3788aa17fa5c9a3cc87734c1dc5790c1c359c7cf4bf97ef26eb034ebd30a"
URL = f"https://raw.githubusercontent.com/marint/libvlc-lgpl/{COMMIT}/dist/libvlc-lgpl.aar"
TARGET = Path(__file__).resolve().parents[1] / "third-party" / "libvlc" / "libvlc-lgpl.aar"


def digest(path):
    with path.open("rb") as source:
        return sha256(source.read()).hexdigest()


def main():
    if TARGET.exists() and digest(TARGET) == SHA256:
        print(TARGET)
        return
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    temporary = TARGET.with_suffix(".download")
    try:
        with urlopen(URL, timeout=60) as response, temporary.open("wb") as file:
            copyfileobj(response, file)
        if digest(temporary) != SHA256:
            raise SystemExit("LibVLC AAR SHA-256 mismatch")
        temporary.replace(TARGET)
    finally:
        temporary.unlink(missing_ok=True)
    print(TARGET)


if __name__ == "__main__":
    main()
