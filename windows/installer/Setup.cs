using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Win32;
using System.Diagnostics;

[assembly: AssemblyTitle(Preview.Name + " 安装程序")]
sealed partial class Setup : WizardForm {
    readonly Label percent;
    readonly TextBox folder;
    readonly CheckBox opt;
    readonly Button browse;
    readonly ActionButton primary, back, open;
    readonly Label next, note, locationLabel;
    sealed class InstalledPath : Label {
        protected override void OnPaint(PaintEventArgs e) {
            TextRenderer.DrawText(e.Graphics,Text,Font,ClientRectangle,ForeColor,
                TextFormatFlags.SingleLine | TextFormatFlags.VerticalCenter |
                TextFormatFlags.PathEllipsis | TextFormatFlags.NoPrefix);
        }
    }
    bool installed, canUpdate, invalidInstall;
    int progress;
    bool finished, menuCreated;
    string root;

    [STAThread]
    static void Main() {
        bool first;
        using (var mutex = new Mutex(true, Preview.Gate, out first)) {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            if (!first) { Preview.Warn("已有安装或卸载窗口打开。"); return; }
            using (var setup = new Setup()) {
                using (var key = Registry.CurrentUser.OpenSubKey(Preview.Reg)) {
                    if (key != null) setup.ShowInstalled(key.GetValue("InstallLocation") as string);
                }
                Application.Run(setup);
            }
        }
    }

    Setup() : this(SystemDpi()) {}

    Setup(float dpi) : base(dpi) {
        SuspendLayout();
        Text = "安装 " + Preview.Name + " " + Hashes.Version;
        title.Text = "安装 " + Preview.Name;
        hint.Text = Preview.Hint;
        caption.Text = "安装位置";
        percent = Line("",216,25,bold,Accent);
        percent.TextAlign = ContentAlignment.MiddleRight;
        percent.Visible = false;
        folder = Put(new TextBox { BackColor = Field, ForeColor = ForeColor, BorderStyle = BorderStyle.None,
            AccessibleName = "安装位置", Text = Destination(DefaultParent()) },300,222,251,22);
        folder.Top = Px(233)-folder.Height/2;
        locationLabel = Put(new InstalledPath { AccessibleName = "安装位置", BackColor = Field,
            UseMnemonic = false, Visible = false },300,215,300,36);
        browse = Put(new Button { Text = "更改", Font = bold, BackColor = Field, ForeColor = Accent,
            FlatStyle = FlatStyle.Flat, Cursor = Cursors.Hand, UseVisualStyleBackColor = false },554,215,52,36);
        browse.FlatAppearance.BorderSize = 0;
        opt = Put(new ShortcutBox { Text = "创建桌面快捷方式", Checked = true,
            ForeColor = Muted, Cursor = Cursors.Hand },260,274,190,32);
        back = Put(new ActionButton("取消",DialogResult.Cancel,Track,ForeColor) { Font = bold },410,369,82,40);
        primary = Put(new ActionButton("开始安装",DialogResult.None,Accent,Ink)
            { Font = bold },504,369,108,40);
        open = Put(new ActionButton("打开 "+Preview.Name,DialogResult.None,Track,ForeColor)
            { Font = bold, Visible = false },354,369,120,40);
        next = Line("",112,48,Font,Accent);
        note = Line("",322,40,Font,Muted);
        next.Visible = note.Visible = false;
        next.TextAlign = ContentAlignment.TopLeft;
        open.Click += delegate { OpenApplication(); };
        AcceptButton = primary;
        CancelButton = back;
        browse.Click += Choose;
        back.Click += delegate {
            if (!installed) { Close(); return; }
            locationLabel.Visible = back.Visible = primary.Visible = open.Visible = next.Visible = note.Visible = false;
            hint.Bounds = Box(258,112,354,60);
            BeginRemoval(root,delegate { ShowInstalled(root); });
        };
        primary.Click += Continue;
        ResumeLayout(true);
        Shown += delegate { primary.Focus(); };
    }

    static bool CanUpdate(Store s) { return Hashes.Build > s.Current && Hashes.Build != s.Blocked; }

    void ShowInstalled(string location) {
        installed = true;
        invalidInstall = false;
        root = location;
        busy = false;
        close.Enabled = true;
        CancelButton = close;
        percent.Visible = folder.Visible = browse.Visible = opt.Visible = false;
        caption.Font = bold;
        caption.ForeColor = ForeColor;
        caption.TextAlign = ContentAlignment.MiddleLeft;
        caption.Bounds = Box(258,178,354,25);
        caption.Text = "安装位置";
        hint.Bounds = Box(258,112,354,60);
        try {
            var s = Store.Installed(root);
            canUpdate = CanUpdate(s);
            hint.Text = "当前版本  " + s.CurrentVersion();
        } catch (Exception) {
            invalidInstall = true;
            title.Text = "无法确认安装信息";
            hint.Text = "请检查原安装目录和程序文件。";
            locationLabel.Visible = primary.Visible = back.Visible = open.Visible = next.Visible = note.Visible = false;
            caption.Visible = false;
            AcceptButton = close;
            Invalidate();
            return;
        }
        Text = title.Text = (canUpdate ? "更新 " : "已安装 ") + Preview.Name;
        if (canUpdate) {
            int w = TextRenderer.MeasureText(hint.Text,Font).Width + Px(8);
            next.Text = "→  新版本  " + Hashes.Version;
            if (w + TextRenderer.MeasureText(next.Text,Font).Width > Px(354)) {
                hint.Height = Px(26);
                next.Bounds = Box(258,139,354,30);
            } else {
                hint.Width = w;
                next.Bounds = new Rectangle(hint.Right,hint.Top,Px(612)-hint.Right,Px(48));
            }
            note.ForeColor = Muted;
            note.Text = Preview.UninstallHint;
        }
        locationLabel.Text = root;
        back.Text = "卸载";
        back.DialogResult = DialogResult.None;
        back.BackColor = Red;
        back.ForeColor = RedInk;
        back.Bounds = canUpdate ? Box(260,369,76,40) : Box(388,369,82,40);
        primary.Text = canUpdate ? "更新到 " + Hashes.Version : "打开 " + Preview.Name;
        if (canUpdate && TextRenderer.MeasureText(primary.Text,bold).Width > Px(120)) primary.Text = "立即更新";
        primary.Play = !canUpdate;
        primary.Bounds = canUpdate ? Box(486,369,126,40) : Box(482,369,130,40);
        caption.Visible = locationLabel.Visible = primary.Visible = back.Visible = true;
        next.Visible = open.Visible = note.Visible = canUpdate;
        AcceptButton = primary;
        ActiveControl = primary;
        Invalidate();
    }

    void OpenApplication() {
        try {
            Process.Start(new ProcessStartInfo(Path.Combine(root,Preview.Launcher)) {
                WorkingDirectory = root, UseShellExecute = false });
            Close();
        } catch (Exception) { hint.Text = "无法打开应用，请检查安装目录。"; }
    }

    static bool UpdateInstalled(string location,Action<int,string> report) {
        var s = Store.Installed(location);
        return s.Exclusive(delegate {
            Store.Require(CanUpdate(s));
            using (var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("base.zip"))
                Maintenance.ApplyPayload(s,Hashes.Build,stream,Hashes.Manifest,report);
            s.RefreshRegistration();
        });
    }

    async Task UpdateApplication() {
        next.Visible = open.Visible = note.Visible = false;
        hint.Bounds = Box(258,112,354,60);
        ShowProgress(10,"正在校验程序文件");
        string error;
        try {
            if (await Task.Run(delegate { return UpdateInstalled(root,Status); })) {
                busy = false;
                Close();
                return;
            }
            error = "请先退出 " + Preview.Name + " 后重试。";
        } catch (Exception) { error = "未能完成更新，请检查安装文件后重试。"; }
        ShowInstalled(root);
        note.Text = error;
        note.ForeColor = RedInk;
        note.Visible = true;
    }

    static string DefaultParent() {
        string parent = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        return Path.Combine(parent,"Programs");
    }
    const string FolderName = Preview.Folder;
    static string Destination(string parent) { return Path.Combine(parent,FolderName); }

    void Choose(object sender, EventArgs args) {
        using (var d = new FolderBrowserDialog { Description = "选择安装位置，将在其中创建 " + FolderName + " 文件夹。", SelectedPath = Path.GetDirectoryName(folder.Text) }) {
            if (d.ShowDialog(this) == DialogResult.OK) folder.Text = Destination(d.SelectedPath);
        }
    }

    void Status(int value, string text) {
        Invoke(new Action(delegate { ShowProgress(value,text); }));
    }

    void ShowProgress(int value, string text) {
        busy = true;
        locationLabel.Visible = folder.Visible = browse.Visible = opt.Visible = primary.Visible = back.Visible = false;
        close.Enabled = false;
        title.Text = installed ? "正在更新" : "正在安装";
        hint.Text = installed ? "更新完成后将自动打开 " + Preview.Name + "。" : "请稍候，安装完成后就可以打开应用。";
        caption.Bounds = Box(258,215,282,25);
        caption.Text = text;
        percent.Bounds = Box(540,215,72,25);
        percent.Text = value + "%";
        percent.Visible = true;
        progress = value;
        Invalidate();
    }

    void EndProgress(bool success, bool desktop) {
        busy = false;
        finished = success;
        close.Enabled = primary.Visible = back.Visible = true;
        percent.Visible = false;
        if (success) {
            title.Text = "安装完成";
            hint.Text = menuCreated ? "你可以从开始菜单打开 " + Preview.Name + "。" :
                "未能创建开始菜单快捷方式，可直接打开 " + Preview.Launcher + "。";
            if (!registered) hint.Text += "\n未能添加系统卸载项，请在安装目录双击 Maintenance.exe 卸载。";
            caption.Bounds = Box(289,210,323,26);
            caption.ForeColor = Muted;
            caption.Font = Font;
            caption.Text = !desktop ? "应用已安装" : desktopCreated ? "已添加桌面快捷方式" : "未能创建桌面快捷方式";
            back.Bounds = Box(388,369,82,40);
            back.Text = "关闭";
            primary.Text = "打开 " + Preview.Name;
            primary.Play = true;
            primary.Bounds = Box(482,369,130,40);
        } else {
            title.Text = "未完成安装";
            hint.Text = "请检查安装位置及可用空间。";
            caption.Bounds = Box(258,178,354,25);
            caption.Text = "安装位置";
            folder.Visible = browse.Visible = opt.Visible = true;
            primary.Text = "重试";
        }
        Invalidate();
        primary.Focus();
    }

    async void Continue(object sender, EventArgs args) {
        if (busy) return;
        if (installed && canUpdate) { await UpdateApplication(); return; }
        if (finished || installed) { OpenApplication(); return; }
        var destination = folder.Text;
        if (destination.Length < 3 || destination[1] != ':' || destination[2] != '\\' ||
            destination.IndexOfAny(Path.GetInvalidPathChars()) >= 0) {
            hint.Text = "请选择本地磁盘上的完整安装路径。";
            return;
        }
        destination = destination.TrimEnd('\\');
        if (!destination.EndsWith("\\"+FolderName,StringComparison.OrdinalIgnoreCase)) {
            folder.Text = Destination(destination+"\\");
            hint.Text = "将创建独立的安装文件夹，请确认安装位置。";
            return;
        }
        var desktop = opt.Checked;
        ShowProgress(0,"检查安装位置…");
        try {
            await Task.Run(delegate { Install(destination, desktop); });
        } catch (Exception e) {
            EndProgress(false,desktop);
            MessageBox.Show(this, e.GetBaseException().Message, Text, MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }
        EndProgress(true,desktop);
    }

    static void Copy(Stream source, string path, string expected) {
        using (var dest = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            source.CopyTo(dest);
        if (expected != null && Preview.Digest(path) != expected)
            throw new IOException("安装文件校验失败，请重新获取安装程序。");
    }

    [System.Runtime.InteropServices.DllImport("kernel32.dll", CharSet=System.Runtime.InteropServices.CharSet.Unicode)]
    static extern bool GetDiskFreeSpaceExW(string folder, out ulong free, IntPtr total, IntPtr allFree);

    void Install(string destination, bool desktop) {
        const int maxLength = 120;
        if (!String.Equals(Path.GetFullPath(destination),destination,StringComparison.OrdinalIgnoreCase))
            throw new IOException("请选择本地磁盘上的完整路径。");
        if (destination.Length > maxLength || destination.StartsWith(@"\\") || destination.IndexOfAny(new[] {'%', ','}) >= 0)
            throw new IOException("请在本地磁盘选择更短的路径，不能含有 % 或逗号。");
        if (Directory.Exists(destination)) {
            Preview.CheckFolder(destination);
            if (Directory.GetFileSystemEntries(destination).Length != 0)
                throw new IOException("安装目录已有文件。请选择其他位置，或先卸载旧版。");
        }
        if (Path.GetDirectoryName(destination) == DefaultParent()) Store.Folder(DefaultParent());
        Preview.CheckFolder(Path.GetDirectoryName(destination));
        ulong free;
        if (!GetDiskFreeSpaceExW(Path.GetDirectoryName(destination), out free, IntPtr.Zero, IntPtr.Zero))
            throw new IOException("无法获取此文件夹的可用空间，请选择其他安装位置。");
        if (free < 1100UL * 1024 * 1024)
            throw new IOException("安装需要至少 1.1 GB 可用空间。");
        InstallSimple(destination, desktop);
    }

    sealed class ShortcutBox : CheckBox {
        protected override void OnPaint(PaintEventArgs e) {
            var g = e.Graphics;
            g.Clear(BackColor);
            g.SmoothingMode = SmoothingMode.AntiAlias;
            int s = Height*18/32, y = (Height-s)/2;
            using (var path = Rounded(new Rectangle(1,y,s-1,s-1),s/3))
            using (var brush = new SolidBrush(Checked ? Accent : Field))
            using (var pen = new Pen(Checked ? Accent : Muted,s/14f)) {
                g.FillPath(brush,path);
                g.DrawPath(pen,path);
            }
            if (Checked) CheckMark(g,Field,0,y,s);
            var label = new Rectangle(Height-4,0,Width-Height,Height);
            TextRenderer.DrawText(g,Text,Font,label,ForeColor,TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
            if (Focused && ShowFocusCues) ControlPaint.DrawFocusRectangle(g,label,ForeColor,BackColor);
        }
    }

    protected override void OnPaint(PaintEventArgs e) {
        base.OnPaint(e);
        if (removing || invalidInstall) return;
        var g = e.Graphics;
        if (busy) {
            var bar = Box(260,254,352,6);
            using (var track = Rounded(bar,bar.Height/2))
            using (var fill = new SolidBrush(Track)) g.FillPath(fill,track);
            if (progress > 0) {
                bar.Width = Math.Max(bar.Height,bar.Width*progress/100);
                using (var line = Rounded(bar,bar.Height/2))
                using (var fill = new SolidBrush(Accent)) g.FillPath(fill,line);
            }
        } else if (finished) {
            PaintMark(g,opt.Checked && !desktopCreated);
        } else {
            using (var path = Rounded(Box(260,211,352,44),Px(8)))
            using (var fill = new SolidBrush(Field)) g.FillPath(fill,path);
            using (var pen = new Pen(Muted,1.5f*scale))
                g.DrawPolygon(pen,new[] {new Point(Px(275),Px(227)),new Point(Px(280),Px(227)),
                    new Point(Px(282),Px(229)),new Point(Px(288),Px(229)),
                    new Point(Px(288),Px(238)),new Point(Px(275),Px(238))});
        }
    }

}
