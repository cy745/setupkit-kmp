"""Build the shared data.kres reader from the hash-checked upstream sources."""
from pathlib import Path
root = Path(__file__).resolve().parents[2]
from player_okio import build_reader

out = root / "build/release/reader"
out.mkdir(parents=True,exist_ok=True)
cache = Path.home()/".gradle/caches/modules-2/files-2.1/com.squareup.okio/okio-mingwx64/3.18.2"
if not (out / "framework/dev/nativedesktop/player/okio/3.18.2-kres/okio-3.18.2-kres.module").exists():
    build_reader(out, next(cache.rglob("*-sources.jar")))
