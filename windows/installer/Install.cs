using System;
using System.IO;
using System.Reflection;
using Microsoft.Win32;

sealed partial class Setup {
    // Shared with isolated integration tests. Only the wizard registers with Windows.
    internal static Store Extract(string destination, Action<int,string> report) {
        Store.Folder(destination);
        var s = new Store(destination);
        Store.Folder(s.Data);
        Store.Folder(s.Versions);
        Store.Require(Directory.GetFileSystemEntries(s.Data).Length == 0);
        Store.Require(Directory.GetFileSystemEntries(s.Versions).Length == 0);
        string launcher = Path.Combine(destination,Preview.Launcher);
        string helper = Path.Combine(destination,"Maintenance.exe");
        Store.Require(!File.Exists(launcher) && !File.Exists(helper) && !File.Exists(s.Archive));
        var assembly = Assembly.GetExecutingAssembly();
        try {
            report(12,"正在安装应用…");
            using (var stream = assembly.GetManifestResourceStream("base.zip"))
                s.Expand(stream,s.Current);
            report(58,"正在核对程序文件…");
            using (var stream = assembly.GetManifestResourceStream("Maintenance.exe"))
                Copy(stream,helper,InstallHashes.Helper);
            s.Previous = 0;
            s.Until = 0;
            s.Save();
            using (var stream = assembly.GetManifestResourceStream("launcher.exe"))
                Copy(stream,launcher,Hashes.Launcher);
            return s;
        } catch {
            s.RemoveApp(s.Current);
            if (File.Exists(s.State)) File.Delete(s.State);
            Preview.CleanFile(launcher,Hashes.Launcher);
            Preview.CleanFile(helper,InstallHashes.Helper);
            throw;
        }
    }
    bool registered, desktopCreated;
    static bool AddLink(string location, bool desktop) {
        try { return Preview.Link(Preview.LinkFolder(desktop),location,true); }
        catch (Exception) { return false; } // Report the missing link on the completion page.
    }
    internal static bool Register(string location, string subkey) {
        try {
            using (var key = Registry.CurrentUser.CreateSubKey(subkey)) {
                Store.Require(key != null && key.ValueCount == 0);
                key.SetValue("InstallLocation",location);
                key.SetValue("UninstallString","\"" + Path.Combine(location,"Maintenance.exe") + "\" --uninstall");
                key.SetValue("DisplayName",Preview.Name);
                key.SetValue("DisplayVersion",Hashes.Version);
                key.SetValue("DisplayIcon",Path.Combine(location,Preview.Launcher) + ",0");
                key.SetValue("Publisher",Preview.Publisher);
                key.SetValue("NoModify",1);
                key.SetValue("NoRepair",1);
                return true;
            }
        } catch (UnauthorizedAccessException) { return false; }
        catch (System.Security.SecurityException) { return false; }
    }
    void InstallSimple(string destination,bool desktop) {
        root = destination;
        Extract(root,Status);
        Status(92,"正在添加开始菜单和卸载入口…");
        menuCreated = AddLink(root,false);
        desktopCreated = desktop && AddLink(root,true);
        registered = Register(root,Preview.Reg);
    }
}
