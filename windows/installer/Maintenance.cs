using System;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

static class Maintenance {
    static void WaitForExit(int pid) {
        try {
            using (var p = Process.GetProcessById(pid))
                Store.Require(p.WaitForExit(30000));
        } catch (ArgumentException) { /* Already closed. */ }
    }

    // The trial opens only the new snapshot. Its original window becomes the live one.
    internal static void Apply(Store s,int target,string sha) {
        Store.Require(target > s.Current && target != s.Blocked && System.Text.RegularExpressions.Regex.IsMatch(sha,"^[0-9a-f]{64}$"));
        Store.FileOK(s.Archive);
        using (var input = File.OpenRead(s.Archive)) {
            Store.Require(Preview.Digest(s.Archive) == sha);
            ApplyPayload(s,target,input,null);
        }
    }
    internal static void ApplyPayload(Store s,int target,Stream input,string expectedManifest,Action<int,string> report=null) {
        Store.Require(target > s.Current && target != s.Blocked);
        s.DropFailed(target);
        s.Expand(input,target,expectedManifest);
        if (report != null) report(68,"正在准备应用数据");
        s.Snapshot(target);
        if (report != null) report(88,"正在验证新版本");
        string nonce = Guid.NewGuid().ToString("N");
        var start = new ProcessStartInfo(Path.Combine(s.App(target),"Player.exe"),s.Id+" "+s.BaseBuild+" "+nonce) {
            UseShellExecute=false, CreateNoWindow=true, WorkingDirectory=s.Data
        };
        using (var ready = new EventWaitHandle(false,EventResetMode.ManualReset,@"Local\"+nonce+".ready"))
        using (var grant = new EventWaitHandle(false,EventResetMode.ManualReset,@"Local\"+nonce+".go"))
        using (var player = Process.Start(start)) {
            var timer = Stopwatch.StartNew();
            while (!ready.WaitOne(50)) {
                if (!player.HasExited && timer.ElapsedMilliseconds<30000) continue;
                if (!player.HasExited) { player.Kill(); player.WaitForExit(); }
                s.Blocked = target;
                s.Save();
                s.DropFailed(target);
                throw new IOException("新版未能启动，继续使用原版本。");
            }
            Store.Require(!player.HasExited);
            Store.Atomic(Path.Combine(s.Data,"runtime.json"),"{\"phase\":1,\"build\":"+target+",\"last\":"+Store.Now+
                         ",\"s1\":0,\"s2\":0,\"c1\":0,\"c2\":0}");
            int obsolete = s.Previous;
            s.Promote(target);
            grant.Set();
            if (obsolete > 0) {
                try { s.DropFailed(obsolete); } catch (IOException) {} catch (UnauthorizedAccessException) {}
            }
        }
    }

    internal static void Remove(Store s) {
        string launcher = Path.Combine(s.Root,Preview.Launcher);
        string[] downloads = {s.Archive,Path.Combine(s.Data,"update.part")};
        // Fail on existing locks before changing the last usable installation or its database.
        Preview.CheckRemoval(launcher);
        Store.Require(Preview.Digest(launcher) == s.LauncherHash);
        Preview.CheckRemoval(s.State);
        string run = Path.Combine(s.Data,"runtime.json");
        foreach (string path in new[]{run,run+".new"}) if (File.Exists(path)) Preview.CheckRemoval(path);
        foreach (string path in downloads) if (File.Exists(path)) Preview.CheckRemoval(path);
        s.CheckRemoval(s.Current);
        if (s.Previous > 0) s.CheckRemoval(s.Previous);
        s.PreserveDatabase();
        foreach (string path in downloads) {
            if (File.Exists(path)) { Store.FileOK(path); File.Delete(path); }
        }
        if (s.Previous > 0) s.RemoveApp(s.Previous);
        s.RemoveApp(s.Current);
        Preview.CleanFile(launcher,s.LauncherHash);
        Store.Require(!File.Exists(launcher));
        if (s.Previous > 0) s.DropDatabase(s.Previous);
        s.DropDatabase(s.Current);
    }
    static void RemoveEmpty(string dir) {
        Preview.CheckFolder(dir);
        if (Directory.GetFileSystemEntries(dir).Length == 0) Directory.Delete(dir);
    }
    internal static void Unregister(Store s, string subkey) {
        using (var key = Registry.CurrentUser.OpenSubKey(subkey)) {
            if (key == null || (string)key.GetValue("InstallLocation") != s.Root) return;
        }
        Registry.CurrentUser.DeleteSubKey(subkey);
    }
    internal static void RemoveState(Store s) {
        string run = Path.Combine(s.Data,"runtime.json");
        foreach (string path in new[]{run,run+".new"}) {
            if (!File.Exists(path)) continue;
            Store.FileOK(path);
            if (new FileInfo(path).Length < 256 && System.Text.RegularExpressions.Regex.IsMatch(
                    File.ReadAllText(path), "^\\{\"phase\":[0-4],\"build\":[0-9]+,\"last\":[0-9]+,\"s1\":[0-9]+,\"s2\":[0-9]+,\"c1\":[0-9]+,\"c2\":[0-9]+\\}$"))
                File.Delete(path);
        }
        File.Delete(s.State);
        RemoveEmpty(s.Data);
        RemoveEmpty(s.Versions);
    }
    // Wait outside the install directory for Windows to release the running image.
    // No file is copied to TEMP. Never interpolate a user path as script text.
    internal static void FinishRemoval(string root) {
        string helper = Path.Combine(root,"Maintenance.exe");
        Store.FileOK(helper);
        const string command = @"
$ErrorActionPreference = 'Stop'
$p = Get-Process -Id $env:ND_PARENT -ErrorAction SilentlyContinue
if ($p -and !$p.WaitForExit(120000)) { exit 1 }
$dir = $env:ND_FOLDER
$file = [IO.Path]::Combine($dir,'Maintenance.exe')
for ($d = [IO.DirectoryInfo]::new($dir); $d; $d = $d.Parent) {
    if ($d.Attributes -band [IO.FileAttributes]::ReparsePoint) { exit 2 }
}
if ([IO.File]::GetAttributes($file) -band [IO.FileAttributes]::ReparsePoint) { exit 3 }
$stream = [IO.File]::OpenRead($file)
try { $digest = [BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash($stream)).Replace('-','') }
finally { $stream.Dispose() }
if ($digest -ne $env:ND_HASH) { exit 4 }
[IO.File]::Delete($file)
if (![IO.Directory]::GetFileSystemEntries($dir).Length) { [IO.Directory]::Delete($dir) }
";
        var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"WindowsPowerShell\v1.0\powershell.exe"),
            "-NoLogo -NoProfile -NonInteractive -Command \""+command+"\"") {
            UseShellExecute=false, CreateNoWindow=true, WorkingDirectory=Environment.SystemDirectory
        };
        start.EnvironmentVariables["ND_PARENT"] = Process.GetCurrentProcess().Id.ToString();
        start.EnvironmentVariables["ND_FOLDER"] = root;
        start.EnvironmentVariables["ND_HASH"] = Preview.Digest(helper);
        using (Process.Start(start)) {}
    }
    internal static bool Uninstall(Store s) {
        Environment.CurrentDirectory = Environment.SystemDirectory;
        string helper = Path.Combine(s.Root,"Maintenance.exe");
        string hash = Preview.Digest(helper);
        Remove(s);
        bool links = true;
        foreach (bool desk in new[]{false,true}) {
            try { Preview.Link(Preview.LinkFolder(desk),s.Root,false); }
            catch (Exception) { links = false; }
        }
        Unregister(s,Preview.Reg);
        RemoveState(s);
        if (!String.Equals(helper,Application.ExecutablePath,StringComparison.OrdinalIgnoreCase)) {
            Preview.CleanFile(helper,hash);
            RemoveEmpty(s.Root);
        }
        return links;
    }
    static int ShowRemoval() {
        bool first;
        using (var mutex = new Mutex(true,Preview.Gate,out first)) {
            if (!first) { Preview.Warn("已有安装或卸载窗口打开。"); return 2; }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            string root = Path.GetDirectoryName(Application.ExecutablePath);
            using (var form = new WizardForm(WizardForm.SystemDpi())) {
                form.BeginRemoval(root,null);
                Application.Run(form);
                if (form.Removed) FinishRemoval(root);
            }
            return 0;
        }
    }
    [STAThread]
    static int Main(string[] args) {
        bool remove = args.Length == 0 || (args.Length == 1 && args[0] == "--uninstall");
        try {
            if (remove) return ShowRemoval();
            bool apply = args.Length == 4 && args[0] == "--apply";
            bool recover = args.Length == 2 && args[0] == "--recover";
            if (!apply && !recover) return 1;
            if (apply) WaitForExit(int.Parse(args[1]));
            var s = new Store(Path.GetDirectoryName(Application.ExecutablePath));
            s.Load();
            bool owner;
            using (var guard = new EventWaitHandle(false,EventResetMode.ManualReset,s.Gate,out owner)) {
                if (!owner) return 2;
                s.Load();
                if (recover) {
                    Store.Require(s.Current == int.Parse(args[1]));
                    if (!s.TryRollback()) {
                        string message = Preview.Name+" 无法正常启动，没有可回退的版本。数据已保留。";
                        if (Preview.Website.Length == 0) Preview.Warn(message);
                        else if (MessageBox.Show(message+"\n要前往下载新版安装包吗？",
                            Preview.Name,MessageBoxButtons.YesNo,MessageBoxIcon.Warning)==DialogResult.Yes)
                            Process.Start(Preview.Website);
                        return 3;
                    }
                    s.RefreshRegistration();
                    try { s.DropFailed(s.Blocked); } catch (IOException) {} catch (UnauthorizedAccessException) {}
                } else {
                    int old = s.Current;
                    int target = int.Parse(args[2]);
                    try {
                        Apply(s,target,args[3]);
                        s.RefreshRegistration();
                        try { Preview.CleanFile(s.Archive,args[3]); } catch (IOException) {}
                        return 0;
                    } catch (Exception) {
                        s.Load();
                        if (s.Current != old) throw;
                        Preview.Warn("更新未完成，继续使用原版本。");
                    }
                }
            }
            Process.Start(new ProcessStartInfo(Path.Combine(s.Root,Preview.Launcher)) {
                UseShellExecute=false, WorkingDirectory=s.Data
            });
            return 0;
        } catch (Exception e) {
            Preview.Warn("操作未完成，已保留当前数据。请关闭应用重试或下载新版。\n"+e.Message);
            return 4;
        }
    }
}
