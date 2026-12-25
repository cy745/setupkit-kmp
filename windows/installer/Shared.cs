using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Security.Cryptography;
using System.Windows.Forms;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;
using System.Runtime.InteropServices;

[assembly: AssemblyProduct(Preview.Name)]
[assembly: AssemblyInformationalVersion(Hashes.Version)]
[assembly: AssemblyVersion("1.0.0.0")]

// Product name, folder, identity, hint, edition and other branding are supplied by the generated
// partial Preview class. This file only holds behavior.
static partial class Preview {
    public const string Reg = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\" + Identity;
    public const string Gate = @"Local\" + Identity + ".Setup";
    public static string LinkFolder(bool desktop) {
        var folder = Environment.GetFolderPath(desktop ? Environment.SpecialFolder.DesktopDirectory :
            Environment.SpecialFolder.Programs, Environment.SpecialFolderOption.Create);
        if (String.IsNullOrEmpty(folder)) throw new IOException("无法访问快捷方式目录。");
        return folder;
    }

    // Native shell links do not require Windows Script Host or write access to the uninstall key.
    [ComImport, Guid("00021401-0000-0000-C000-000000000046")] class ShellLink {}
    [ComImport, Guid("000214F9-0000-0000-C000-000000000046"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ILink {
        void GetPath([Out, MarshalAs(UnmanagedType.LPWStr)] System.Text.StringBuilder value, int n, IntPtr data, uint flags);
        void GetIDList(out IntPtr value);
        void SetIDList(IntPtr value);
        void GetDescription([Out, MarshalAs(UnmanagedType.LPWStr)] System.Text.StringBuilder value, int n);
        void SetDescription([MarshalAs(UnmanagedType.LPWStr)] string value);
        void GetWorkingDirectory(IntPtr value, int n);
        void SetWorkingDirectory([MarshalAs(UnmanagedType.LPWStr)] string value);
        void GetArguments([Out, MarshalAs(UnmanagedType.LPWStr)] System.Text.StringBuilder value, int n);
        void SetArguments([MarshalAs(UnmanagedType.LPWStr)] string value);
        void GetHotkey(out short value);
        void SetHotkey(short value);
        void GetShowCmd(out int value);
        void SetShowCmd(int value);
        void GetIconLocation(IntPtr value, int n, out int index);
        void SetIconLocation([MarshalAs(UnmanagedType.LPWStr)] string value, int index);
        void SetRelativePath([MarshalAs(UnmanagedType.LPWStr)] string value, uint reserved);
        void Resolve(IntPtr hwnd, uint flags);
        void SetPath([MarshalAs(UnmanagedType.LPWStr)] string value);
    }
    static bool Ours(string path, string exe) {
        if (!File.Exists(path) || (File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0) return false;
        var link = (ILink)new ShellLink();
        try {
            ((System.Runtime.InteropServices.ComTypes.IPersistFile)link).Load(path,0);
            var buf = new System.Text.StringBuilder(1024);
            link.GetPath(buf,buf.Capacity,IntPtr.Zero,4);
            if (!String.Equals(buf.ToString(),exe,StringComparison.OrdinalIgnoreCase)) return false;
            link.GetArguments(buf,buf.Capacity);
            if (buf.Length != 0) return false;
            link.GetDescription(buf,buf.Capacity);
            return buf.ToString() == Name;
        } catch (COMException) { return false; }
        finally { Marshal.FinalReleaseComObject(link); }
    }
    public static bool Link(string folder, string root, bool create) {
        var exe = Path.Combine(root,Launcher);
        foreach (string suffix in new[]{""," (Windows)"}) {
            string file = Path.Combine(folder,Name + suffix + ".lnk");
            if (Ours(file,exe)) {
                if (create) return true;
                File.Delete(file);
                continue;
            }
            if (!create || File.Exists(file) || Directory.Exists(file)) continue;
            string tmp = Path.Combine(folder,Guid.NewGuid().ToString("N")+".lnk");
            var link = (ILink)new ShellLink();
            try {
                link.SetPath(exe);
                link.SetWorkingDirectory(root);
                link.SetIconLocation(exe,0);
                link.SetDescription(Name);
                ((System.Runtime.InteropServices.ComTypes.IPersistFile)link).Save(tmp,true);
                Store.Require(Ours(tmp,exe));
                File.Move(tmp,file);
                return true;
            } finally {
                Marshal.FinalReleaseComObject(link);
                if (File.Exists(tmp)) File.Delete(tmp);
            }
        }
        return !create;
    }
    public static string Digest(string path) {
        using (var input = File.OpenRead(path))
        using (var hash = SHA256.Create())
            return BitConverter.ToString(hash.ComputeHash(input)).Replace("-", "").ToLowerInvariant();
    }
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern SafeFileHandle CreateFileW(string path, uint access, uint share, IntPtr security,
                                             uint creation, uint flags, IntPtr template);
    [DllImport("kernel32.dll", SetLastError=true)]
    static extern bool GetFileInformationByHandleEx(SafeFileHandle handle, int kind, out FileTag tag, int size);
    [StructLayout(LayoutKind.Sequential)]
    struct FileTag { public uint attributes, tag; }

    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern uint GetFinalPathNameByHandleW(SafeFileHandle handle, System.Text.StringBuilder buffer,
                                                   uint length, uint flags);
    public static void CheckFolder(string folder) {
        var drive = new DriveInfo(Path.GetPathRoot(folder));
        if (drive.DriveType != DriveType.Fixed)
            throw new IOException("请选择本地固定磁盘。");
        // A per-user wizard need not open unrelated ancestors above the selected directory.
        // Check its resolved path as well as the tag. The native installer still pins every ancestor.
        var p = new DirectoryInfo(folder);
        // Read the directory object itself, including reparse tags, without enumerating its parent.
        using (var pin = CreateFileW(p.FullName, 0x80, 3, IntPtr.Zero, 3, 0x02200000, IntPtr.Zero)) {
            FileTag info;
            if (pin.IsInvalid || !GetFileInformationByHandleEx(pin, 9, out info, 8))
                throw new IOException("无法核对安装目录，请选择其他位置。错误 " + Marshal.GetLastWin32Error());
            var actual = new System.Text.StringBuilder(32768);
            uint length = GetFinalPathNameByHandleW(pin, actual, 32768, 0);
            if (info.tag != 0 || (info.attributes & 0x450) != 0x10 || length == 0 || length >= 32768 ||
                !String.Equals(actual.ToString(), @"\\?\" + p.FullName, StringComparison.OrdinalIgnoreCase))
                throw new IOException("请选择本地普通文件夹，不能使用链接。");
        }
    }
    public static void CheckRemoval(string path) {
        Store.FileOK(path);
        // Probe DELETE access without delete-on-close. Existing readers may deny sharing.
        using (var file = CreateFileW(path,0x10000,7,IntPtr.Zero,3,0x00200000,IntPtr.Zero)) {
            if (file.IsInvalid || (File.GetAttributes(path) & FileAttributes.ReadOnly) != 0)
                throw new IOException("文件无法移除，请检查文件占用和权限。");
        }
    }
    public static void CleanFile(string path, string sha) {
        if (!File.Exists(path) || String.IsNullOrEmpty(sha)) return;
        CheckFolder(Path.GetDirectoryName(path));
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) == 0 && Digest(path) == sha)
            File.Delete(path);
    }
    public static void Warn(string text) {
        MessageBox.Show(text, Name, MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }
}
