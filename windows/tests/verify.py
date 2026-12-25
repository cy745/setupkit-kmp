"""Isolated Windows regression using temporary shortcuts and a synthetic database."""
from pathlib import Path
import json, os, sqlite3, struct, subprocess, sys, tempfile, time, zlib, zipfile
from contextlib import closing
installer_dir = Path(__file__).resolve().parents[1]/"installer"
sys.path.insert(0, str(installer_dir))
import package

def compile_player(folder):
    libs = Path(__file__).resolve().parents[1]/"sdk/build/classes/kotlin/mingwX64/main"
    sdk = libs/"klib/setupkit-runtime"
    version = next(line.split("=")[1] for line in (sdk/"default/manifest").read_text().splitlines()
                   if line.startswith("compiler_version="))
    compiler = Path.home()/".konan"/("kotlin-native-prebuilt-windows-x86_64-"+version)/"bin/kotlinc-native.bat"
    cache = Path.home()/".gradle/caches/modules-2/files-2.1/com.squareup.okio/okio-mingwx64/3.18.2"
    okio = next(cache.rglob("okio-mingwX64Main-*.klib"))
    exe = folder/"Player.exe"
    subprocess.run([compiler,Path(__file__).resolve().with_name("VerifyPlayer.kt"),"-library",sdk,
                    "-library",libs/"cinterop/setupkit-runtime-cinterop-session","-library",okio,"-o",exe],check=True)
    return exe


def make_png():
    """A valid RGBA 1x1 PNG generated here with no external assets."""
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)
    ihdr = struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) +
            chunk(b"IDAT", zlib.compress(b"\x00\x00\x00\x00\x00")) + chunk(b"IEND", b""))


def sql(db, query):
    with closing(sqlite3.connect(db)) as c, c:
        return c.execute(query).fetchall()


def verify(folder, profile, installer=None):
    csc = Path(os.environ["SystemRoot"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    subprocess.run([csc,"/nologo","/codepage:65001","/r:System.Windows.Forms.dll","/r:System.Drawing.dll",
                    "/win32manifest:"+str((installer_dir/"app.manifest")),"/out:Verify.exe",Path(__file__).resolve().with_name("Verify.cs")],
                   cwd=folder, check=True)
    if installer:
        # Inspect a fresh installation only. Never launch the supplied app or bind to its profile.
        local = folder / installer.name
        import shutil
        shutil.copyfile(installer, local)
        assert package.sha_file(local) == package.sha_file(installer)
        subprocess.run([folder/"Verify.exe","extract",local],cwd=folder,timeout=120,check=True)
        root = folder/"install"
        state = json.loads((root/"data/state.json").read_text())
        assert state["previous"] == 0
        version = root/"versions"/str(state["current"])
        with zipfile.ZipFile(sys.argv[2]) as update:
            assert set(update.namelist()) == {p.relative_to(version).as_posix() for p in version.rglob("*") if p.is_file()}
            for name in update.namelist():
                with update.open(name) as a, (version/name).open("rb") as b:
                    while True:
                        part = a.read(1024*1024)
                        assert part == b.read(1024*1024),name
                        if not part: break
        subprocess.run([folder/"Verify.exe","remove"],cwd=folder,timeout=120,check=True)
        assert [p.name for p in root.iterdir()] == ["Maintenance.exe"]
        print("PASS installer payload, zip, shortcut collision, uninstall layout and removal:",state["current"])
        return
    player = compile_player(folder)
    icon = folder/"demo.png"
    icon.write_bytes(make_png())
    runtime = folder/"empty"
    runtime.mkdir()
    cfg = dict(id="com.example.demo",displayName="示例",versionName="1.0.0",buildNumber=101,downloadPage="",
               executable="Example.exe",entryFile=str(player),icon=str(icon),banner="",publisher="Demo",
               folder="Example", installHint="",uninstallHint="",accent="",database=profile.name+"/test.db",
               runtimeSha256="",runtimeDirectory=str(runtime))
    package.package(cfg,folder/"out")
    root = folder/"install"
    data = root/"data"
    db = profile/"test.db"
    sql(db,"create table notes(text)")
    sql(db,"insert into notes values('old')")
    def driver(*args, fail=False):
        r = subprocess.run([folder/"Verify.exe",*args],cwd=folder,timeout=50,
                           stderr=subprocess.PIPE if fail else None)
        assert r.returncode == int(fail), args

    def state():
        return json.loads((data/"state.json").read_text())

    def wait_start(candidate=False):
        marker = data/"started.txt"
        for _ in range(200):
            if marker.exists() and marker.stat().st_size:
                break
            time.sleep(.05)
        pid = marker.read_text()
        assert pid.isdigit()
        marker.unlink()
        if candidate:
            assert (data/"ready.txt").read_text() == pid
            (data/"ready.txt").unlink()
        time.sleep(.15)

    def apply(build, bad=False, blocked=False):
        archive = data/"update.zip"
        cfg["buildNumber"] = build
        cfg["versionName"] = "1.0."+str(build-101)
        package.archive(archive,[],player,package.manifest_text(cfg,[],player))
        if bad or blocked:
            driver("apply",str(build),"0"*64 if bad else package.sha_file(archive),fail=True)
            archive.unlink()
        else:
            fixture = data/"fixture.zip"
            archive.rename(fixture)
            (data/"offer").write_text(str(build)+" "+package.sha_file(fixture))
            subprocess.run([launcher],check=True,timeout=10)
            wait_start(True)
            assert state()["current"] == build and state()["previous"] == 101
            fixture.unlink()
            assert not archive.exists()

    driver("extract")
    launcher = root/"Example.exe"
    subprocess.run([launcher],check=True,timeout=10)
    wait_start()
    ident = state()["id"]
    apply(102,bad=True)
    assert state()["current"] == 101 and not (root/"versions/102").exists()
    # The outer archive is intact but the manifest promises a different player.
    archive = data/"update.zip"
    manifest = package.manifest_text(cfg,[],player).replace(package.sha_file(player),"0"*64)
    package.archive(archive,[],player,manifest)
    driver("apply","102",package.sha_file(archive),fail=True)
    archive.unlink()
    assert state()["current"] == 101 and state()["blocked"] == 0
    assert {p.name for p in (root/"versions").iterdir()} == {"101"}
    # Re-delivering the same build with a correct manifest must succeed.
    apply(102)
    failed = Path(str(db)+".nd-"+ident+"-102")
    sql(failed,"insert into notes values('bad')")
    for crash in range(2):
        subprocess.run([launcher],check=True,timeout=10)
        wait_start()
        assert state()["current"] == 102
        assert json.loads((data/"runtime.json").read_text())["phase"] == 3
    subprocess.run([launcher],check=True,timeout=10)
    wait_start()
    assert state()["blocked"] == 102 and state()["current"] == 101 and not failed.exists()
    apply(102,blocked=True)
    # Reopening a blocked package cannot reapply it. A newer setup uses the same trial path.
    driver("blocked",package.package(cfg,folder/"blocked"))
    cfg.update(buildNumber=103,versionName="1.0.2")
    driver("upgrade",package.package(cfg,folder/"upgrade"))
    wait_start(True)
    assert state()["current"] == 103 and state()["previous"] == 101
    driver("blocked",folder/"out/Example-Setup-x64.exe")
    live = Path(str(db)+".nd-"+ident+"-103")
    assert sql(live,"select * from notes") == [("old",)]
    sql(live,"insert into notes values('good')")
    keep = root/"keep.txt"
    keep.write_text("keep")
    # A sharing violation must leave both installations and the live DB usable.
    before = state()
    for locked in (launcher, root/"versions/103/Player.exe", live, data/"runtime.json"):
        with locked.open("rb"):
            driver("remove",fail=True)
        assert state() == before and launcher.exists()
        for build in ("101", "103"):
            assert (root/"versions"/build/"nd-manifest").exists()
            assert (root/"versions"/build/"Player.exe").exists()
        assert live.exists() and sql(live,"select * from notes") == [("old",),("good",)]
        assert sql(db,"select * from notes") == [("old",)]
    driver("retry")
    assert not launcher.exists() and not data.exists() and not (root/"versions").exists()
    assert not live.exists() and sql(db,"select * from notes") == [("old",),("good",)]
    assert keep.read_text() == "keep"
    print("PASS Example 101 -> 102 -> crash recovery 101 -> 103 -> remove, DB and PID verified")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="NDVerify") as tmp, \
         tempfile.TemporaryDirectory(prefix="NDVerify",dir=os.environ["APPDATA"]) as profile:
        if len(sys.argv) not in (1,3):
            raise SystemExit("verify.py [installer.exe update.zip]")
        verify(Path(tmp).resolve(),Path(profile).resolve(),Path(sys.argv[1]).resolve() if len(sys.argv)==3 else None)
