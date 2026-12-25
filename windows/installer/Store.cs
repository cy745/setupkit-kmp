using System;
using System.IO;
using System.Threading;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;
using System.Runtime.InteropServices;
using System.Collections.Generic;
using Map = System.Collections.Generic.Dictionary<string,string>;

// One atomic selector always selects BOTH the program and the database.
sealed class Store {
    public readonly string Root, Data, Versions;
    public int BaseBuild { get; private set; }
    public string LauncherHash { get; private set; }
    string baseManifest;
    public int Current = Hashes.Build, Previous, Blocked;
    public long Until;
    public string Id = Guid.NewGuid().ToString("N");
    public string Gate { get { return @"Local\NativeDesktop." + Id; } }
    public string State { get { return Path.Combine(Data,"state.json"); } }
    public string Archive { get { return Path.Combine(Data,"update.zip"); } }
    public string App(int v) { return Path.Combine(Versions,v.ToString()); }
    public string Db(int v) {
        Require(Preview.Database.Length > 0);
        string root = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
        Require(Path.IsPathRooted(root));
        string path = Path.Combine(root,Preview.Database.Replace('/',Path.DirectorySeparatorChar));
        return v == BaseBuild ? path : path+".nd-"+Id+"-"+v;
    }
    public Store(string root) {
        Root = root;
        BaseBuild = Hashes.Build;
        LauncherHash = Hashes.Launcher;
        baseManifest = Hashes.Manifest;
        Data = Path.Combine(root,"data");
        Versions = Path.Combine(root,"versions");
    }
    // One installer process manages one installation. Reflection-only assemblies cannot
    // be reloaded from bytes. Reject a replaced helper when returning from confirmation.
    static System.Reflection.Assembly metadata;
    static string helperHash;
    // The original launcher defines which build uses the unsuffixed database.
    // Read its companion's constants as metadata, without executing installed code.
    public static Store Installed(string root) {
        Require(!String.IsNullOrEmpty(root) && root.Length > 3 && root[1] == ':' &&
                String.Equals(Path.GetFullPath(root),root,StringComparison.OrdinalIgnoreCase));
        var s = new Store(root);
        string helper = Path.Combine(root,"Maintenance.exe");
        FileOK(helper);
        if (!String.Equals(helper,typeof(Store).Assembly.Location,StringComparison.OrdinalIgnoreCase)) {
            Require(new FileInfo(helper).Length <= 32*1024*1024);
            using (File.OpenRead(helper)) {
                string hash = Preview.Digest(helper);
                if (metadata == null) {
                    metadata = System.Reflection.Assembly.ReflectionOnlyLoad(File.ReadAllBytes(helper));
                    helperHash = hash;
                }
                Require(hash == helperHash);
            }
            var product = metadata.GetType("Preview",true);
            Require((string)product.GetField("Identity").GetRawConstantValue() == Preview.Identity &&
                    (string)product.GetField("Launcher").GetRawConstantValue() == Preview.Launcher &&
                    (string)product.GetField("Database").GetRawConstantValue() == Preview.Database);
            var hashes = metadata.GetType("Hashes",true);
            s.BaseBuild = (int)hashes.GetField("Build").GetRawConstantValue();
            s.LauncherHash = (string)hashes.GetField("Launcher").GetRawConstantValue();
            s.baseManifest = (string)hashes.GetField("Manifest").GetRawConstantValue();
            Require(s.BaseBuild > 0);
        }
        s.Load();
        string launcher = Path.Combine(root,Preview.Launcher);
        FileOK(launcher);
        Require(Preview.Digest(launcher) == s.LauncherHash);
        return s;
    }
    public string CurrentVersion() {
        string file = Manifest(Current);
        FileOK(file);
        Require(new FileInfo(file).Length <= 1048576);
        using (var r = File.OpenText(file)) return VersionName(r.ReadLine(),Current);
    }
    public bool Exclusive(Action operation) {
        bool owner;
        using (var guard = new EventWaitHandle(false,EventResetMode.ManualReset,Gate,out owner)) {
            if (!owner) return false;
            string id = Id;
            int current = Current;
            Load();
            Require(id == Id && current == Current);
            operation();
            return true;
        }
    }
    public static void Require(bool ok) {
        if (!ok) throw new InvalidDataException("无法核对应用文件。");
    }
    public static void Folder(string path) {
        if (!Directory.Exists(path)) {
            Folder(Path.GetDirectoryName(path));
            Directory.CreateDirectory(path);
        }
        Preview.CheckFolder(path);
    }
    public static void FileOK(string path) {
        Preview.CheckFolder(Path.GetDirectoryName(path));
        Require((File.GetAttributes(path) & (FileAttributes.Directory|FileAttributes.ReparsePoint)) == 0);
    }
    public void Load() {
        Preview.CheckFolder(Root);
        Preview.CheckFolder(Versions);
        FileOK(State);
        Require(new FileInfo(State).Length < 256);
        var m = Regex.Match(File.ReadAllText(State),
            "^\\{\"current\":([1-9][0-9]*),\"previous\":([0-9]+),\"until\":([0-9]+),\"blocked\":([0-9]+),\"id\":\"([0-9a-f]{32})\"\\}$");
        Require(m.Success);
        Current = int.Parse(m.Groups[1].Value);
        Previous = int.Parse(m.Groups[2].Value);
        Until = long.Parse(m.Groups[3].Value);
        Blocked = int.Parse(m.Groups[4].Value);
        Id = m.Groups[5].Value;
        Require(Current >= BaseBuild && (Previous == 0 || Previous >= BaseBuild) && Previous < Current && Current != Blocked);
    }
    public void Save() {
        string text = "{\"current\":" + Current + ",\"previous\":" + Previous + ",\"until\":" + Until +
                      ",\"blocked\":" + Blocked + ",\"id\":\"" + Id + "\"}";
        Atomic(State,text);
    }
    public static void Atomic(string path,string text) {
        string tmp = path+"."+Guid.NewGuid().ToString("N");
        using (var stream = new FileStream(tmp,FileMode.CreateNew,FileAccess.Write,FileShare.None)) {
            byte[] bytes = Encoding.ASCII.GetBytes(text);
            stream.Write(bytes,0,bytes.Length);
            stream.Flush(true);
        }
        if (File.Exists(path)) File.Replace(tmp,path,null);
        else File.Move(tmp,path);
    }
    public static long Now { get { return DateTimeOffset.UtcNow.ToUnixTimeSeconds(); } }
    public bool CanRevert() {
        if (Previous == 0 || Previous == Blocked || Now > Until) return false;
        try {
            if (Preview.Database.Length != 0) {
                string old = Db(Previous);
                FileOK(old);
                IntPtr db = IntPtr.Zero;
                try {
                    if (sqlite3_open_v2(Encoding.UTF8.GetBytes(old+"\0"),out db,1,IntPtr.Zero)!=0 ||
                        sqlite3_exec(db,"SELECT count(*) FROM sqlite_master",
                                     IntPtr.Zero,IntPtr.Zero,IntPtr.Zero)!=0) return false;
                } finally { if (db!=IntPtr.Zero) sqlite3_close(db); }
            }
            foreach (var item in Files(Previous)) {
                string path = Path.Combine(App(Previous),item.Key);
                FileOK(path);
                if (Preview.Digest(path) != item.Value) return false;
            }
            return true;
        } catch (InvalidDataException) { return false; }
          catch (IOException) { return false; }
          catch (UnauthorizedAccessException) { return false; }
    }
    public bool TryRollback() {
        string run = Path.Combine(Data,"runtime.json");
        FileOK(run);
        Require(new FileInfo(run).Length < 256 && File.ReadAllText(run).StartsWith(
            "{\"phase\":4,\"build\":"+Current+",",StringComparison.Ordinal));
        if (!CanRevert()) return false;
        Blocked = Current;
        Current = Previous;
        Previous = 0;
        Until = 0;
        Save();
        return true;
    }
    public void Promote(int target) {
        Require(target > Current && target != Blocked);
        Previous = Current;
        Current = target;
        Until = Now + 7 * 86400;
        Save();
    }
    string Manifest(int v) { return Path.Combine(App(v),"nd-manifest"); }
    static string VersionName(string header,int v) {
        var parts = header.Split('|');
        Require(parts.Length==3 && parts[0]==Preview.Identity && parts[1]==v.ToString() &&
            Regex.IsMatch(parts[2],@"\A[A-Za-z0-9._+-]{1,64}\z"));
        return parts[2];
    }
    public void RefreshRegistration() {
        try {
            using (var key = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(Preview.Reg,true)) {
                if (key==null || !String.Equals(key.GetValue("InstallLocation") as string,Root,StringComparison.OrdinalIgnoreCase)) return;
                using (var r = File.OpenText(Manifest(Current)))
                    key.SetValue("DisplayVersion",VersionName(r.ReadLine(),Current));
            }
        } catch (IOException) {} catch (UnauthorizedAccessException) {}
    }
    Map Files(int v, string directory=null) {
        string path = Path.Combine(directory ?? App(v),"nd-manifest");
        FileOK(path);
        Require(new FileInfo(path).Length <= 1048576);
        if (v == BaseBuild) Require(Preview.Digest(path) == baseManifest);
        string[] lines = File.ReadAllLines(path,Encoding.ASCII);
        Require(lines.Length > 1);
        VersionName(lines[0],v);
        var files = new Map(StringComparer.OrdinalIgnoreCase);
        for (int i=1; i<lines.Length; i++) {
            string[] pair = lines[i].Split('|');
            Require(pair.Length == 2 && Regex.IsMatch(pair[0],@"\A[0-9a-f]{64}\z"));
            foreach (string part in pair[1].Split('/')) {
                Require(Regex.IsMatch(part,@"\A[a-zA-Z0-9._+ @()-]+\z") && !part.EndsWith(".") && !part.EndsWith(" "));
                Require(!Regex.IsMatch(part,@"^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\.|$)",RegexOptions.IgnoreCase));
            }
            Require(!files.ContainsKey(pair[1]) && !String.Equals(pair[1],"nd-manifest",StringComparison.OrdinalIgnoreCase));
            files.Add(pair[1],pair[0]);
        }
        Require(files.ContainsKey("Player.exe"));
        return files;
    }
    static void Extract(ZipArchiveEntry entry, string path, List<string> created) {
        Folder(Path.GetDirectoryName(path));
        using (var src = entry.Open())
        using (var dest = new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None)) {
            created.Add(path);
            var buf = new byte[65536];
            int n;
            while ((n=src.Read(buf,0,buf.Length))!=0) {
                Require(dest.Position+n <= entry.Length);
                dest.Write(buf,0,n);
            }
            Require(dest.Position == entry.Length);
        }
    }
    public void Expand(Stream input,int v,string expectedManifest=null) {
        Require(!Directory.Exists(App(v)));
        using (var zip = new ZipArchive(input,ZipArchiveMode.Read,true)) {
            var manifest = zip.GetEntry("nd-manifest");
            Require(manifest != null && manifest.Length <= 1048576 && zip.Entries.Count <= 4096);
            string stage = Path.Combine(Versions,".stage-"+Guid.NewGuid().ToString("N"));
            var created = new List<string>();
            try {
                string index = Path.Combine(stage,"nd-manifest");
                Extract(manifest,index,created);
                if (expectedManifest != null) Require(Preview.Digest(index) == expectedManifest);
                var allow = Files(v,stage);
                Require(zip.Entries.Count == allow.Count+1);
                long remaining = 2147483648L;
                foreach (var entry in zip.Entries) {
                    if (entry == manifest) continue;
                    string sha;
                    Require(allow.TryGetValue(entry.FullName,out sha));
                    allow.Remove(entry.FullName);
                    remaining -= entry.Length;
                    Require(remaining >= 0);
                    string path = Path.Combine(stage,entry.FullName.Replace('/',Path.DirectorySeparatorChar));
                    Extract(entry,path,created);
                    Require(Preview.Digest(path) == sha);
                }
                Require(allow.Count == 0);
                Directory.Move(stage,App(v));
            } catch {
                // A broken manifest cannot identify a partial file. Only undo our CreateNew calls.
                foreach (string path in created) {
                    try {
                        FileOK(path);
                        File.Delete(path);
                        TrimEmpty(Path.GetDirectoryName(path),stage);
                    } catch (IOException) {} catch (UnauthorizedAccessException) {}
                }
                throw;
            }
        }
    }
    static void TrimEmpty(string dir,string root) {
        while (dir.Length >= root.Length && Directory.Exists(dir)) {
            Preview.CheckFolder(dir);
            if (Directory.GetFileSystemEntries(dir).Length != 0) break;
            Directory.Delete(dir);
            dir = Path.GetDirectoryName(dir);
        }
    }
    public void RemoveApp(int v) {
        if (!Directory.Exists(App(v))) return;
        Preview.CheckFolder(App(v));
        foreach (var pair in Files(v)) {
            string path = Path.Combine(App(v),pair.Key.Replace('/',Path.DirectorySeparatorChar));
            Preview.CleanFile(path,pair.Value);
            TrimEmpty(Path.GetDirectoryName(path),App(v));
        }
        File.Delete(Manifest(v));
        if (Directory.GetFileSystemEntries(App(v)).Length == 0) Directory.Delete(App(v));
    }
    public void DropFailed(int v) {
        Require(v != Current && v != Previous);
        RemoveApp(v);
        DropDatabase(v);
    }
    IEnumerable<string> DatabaseFiles(int v) {
        if (v == BaseBuild || Preview.Database.Length == 0) yield break;
        foreach (string suffix in new[]{"-wal","-shm","-journal",".lck",""}) {
            string path = Db(v)+suffix;
            if (File.Exists(path)) yield return path;
        }
    }
    public void DropDatabase(int v) {
        foreach (string path in DatabaseFiles(v)) { FileOK(path); File.Delete(path); }
    }
    public void CheckRemoval(int v) {
        if (Directory.Exists(App(v))) {
            Preview.CheckRemoval(Manifest(v));
            foreach (string name in Files(v).Keys) {
                string path = Path.Combine(App(v),name.Replace('/',Path.DirectorySeparatorChar));
                if (File.Exists(path)) Preview.CheckRemoval(path);
            }
        }
        foreach (string path in DatabaseFiles(v)) Preview.CheckRemoval(path);
    }
    // SQLite online backup includes committed WAL pages and excludes unfinished writes.
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern int sqlite3_open_v2(byte[] name,out IntPtr db,int flags,IntPtr vfs);
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern int sqlite3_exec(IntPtr db,string sql,IntPtr callback,IntPtr arg,IntPtr error);
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern IntPtr sqlite3_backup_init(IntPtr to,string dst,IntPtr from,string src);
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern int sqlite3_backup_step(IntPtr copy,int pages);
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern int sqlite3_backup_finish(IntPtr copy);
    [DllImport("winsqlite3",CallingConvention=CallingConvention.Cdecl)]
    static extern int sqlite3_close(IntPtr db);
    public void Snapshot(int target) {
        Require(target > Current && target != Blocked);
        if (Preview.Database.Length == 0) return;
        // A newly installed app may never have opened its database. Let the trial initialize it.
        if (Current == BaseBuild && !File.Exists(Path.Combine(Data,"runtime.json"))) {
            try { File.GetAttributes(Db(Current)); }
            catch (FileNotFoundException) { return; }
            catch (DirectoryNotFoundException) { return; }
        }
        CopyDatabase(Db(Current),Db(target),true);
    }
    public void PreserveDatabase() {
        if (Preview.Database.Length == 0 || Current == BaseBuild) return;
        CopyDatabase(Db(Current),Db(BaseBuild),false);
    }
    static void CopyDatabase(string from,string to,bool fresh) {
        FileOK(from);
        Folder(Path.GetDirectoryName(to));
        if (fresh || !File.Exists(to)) { using (File.Open(to,FileMode.CreateNew)) {} }
        else FileOK(to);
        IntPtr src=IntPtr.Zero, dst=IntPtr.Zero;
        try {
            Require(sqlite3_open_v2(Encoding.UTF8.GetBytes(from+"\0"),out src,1,IntPtr.Zero)==0);
            Require(sqlite3_open_v2(Encoding.UTF8.GetBytes(to+"\0"),out dst,2,IntPtr.Zero)==0);
            IntPtr copy = sqlite3_backup_init(dst,"main",src,"main");
            Require(copy!=IntPtr.Zero);
            int result = sqlite3_backup_step(copy,-1);
            Require(sqlite3_backup_finish(copy)==0 && result==101);
        } finally {
            if (src!=IntPtr.Zero) sqlite3_close(src);
            if (dst!=IntPtr.Zero) sqlite3_close(dst);
        }
    }
}
