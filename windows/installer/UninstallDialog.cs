using System;
using System.Drawing;
using System.Threading.Tasks;
using System.Windows.Forms;

// Both the downloaded setup and the installed Windows uninstall entry host this page.
partial class WizardForm {
    ActionButton cancelRemoval, confirmRemoval;
    string removalRoot;
    Action returnToSetup;
    protected bool removing;
    internal bool Removed { get; private set; }

    internal void BeginRemoval(string root, Action cancel) {
        removing = true;
        removalRoot = root;
        returnToSetup = cancel;
        if (cancelRemoval == null) {
            cancelRemoval = Put(new ActionButton("取消",DialogResult.Cancel,Accent,Ink) { Font = bold },398,369,94,40);
            confirmRemoval = Put(new ActionButton("确认卸载",DialogResult.None,Red,RedInk) { Font = bold },504,369,108,40);
            cancelRemoval.Click += delegate {
                if (busy) return;
                if (Removed || returnToSetup == null) { Close(); return; }
                removing = showNotice = false;
                cancelRemoval.Visible = confirmRemoval.Visible = false;
                returnToSetup();
            };
            confirmRemoval.Click += RemoveApplication;
        }
        SetRemovalPage("confirm");
    }

    void SetRemovalPage(string page) {
        bool confirm = page == "confirm", running = page == "running";
        Removed = page == "done" || page == "links";
        busy = false;
        close.Enabled = true;
        Text = "卸载 " + Preview.Name;
        title.Text = confirm ? Text+"？" : Removed ? "已卸载 "+Preview.Name : "卸载未完成";
        hint.Text = confirm ? "将移除应用程序和快捷方式。" :
            page == "done" ? "已移除应用程序和快捷方式。" :
            page == "links" ? "应用已卸载，部分快捷方式未能移除。" :
            running ? Preview.Name+" 正在运行，请先退出后重试。" : "请检查安装目录和文件占用情况后重试。";
        caption.Font = Font;
        caption.ForeColor = Muted;
        caption.TextAlign = ContentAlignment.TopLeft;
        caption.Bounds = Box(289,212,323,128);
        caption.Text = Removed ? Preview.UninstallHint.Replace("会保留","已保留") :
            running ? Preview.UninstallHint.Replace("会保留","未更改") : Preview.UninstallHint;
        showNotice = page != "error" && caption.Text.Length > 0;
        caption.Visible = showNotice;
        cancelRemoval.Enabled = cancelRemoval.Visible = true;
        cancelRemoval.Bounds = Box(Removed ? 518 : confirm ? 398 : 412,369,94,40);
        cancelRemoval.BackColor = confirm || Removed ? Accent : Track;
        cancelRemoval.ForeColor = confirm || Removed ? Ink : ForeColor;
        cancelRemoval.Text = Removed ? "关闭" : "取消";
        confirmRemoval.Visible = confirmRemoval.Enabled = !Removed;
        confirmRemoval.Bounds = confirm ? Box(504,369,108,40) : Box(518,369,94,40);
        confirmRemoval.BackColor = confirm ? Red : Accent;
        confirmRemoval.ForeColor = confirm ? RedInk : Ink;
        confirmRemoval.Text = confirm ? "确认卸载" : "重试";
        AcceptButton = CancelButton = cancelRemoval;
        ActiveControl = cancelRemoval;
        Invalidate();
    }

    async void RemoveApplication(object sender,EventArgs args) {
        if (busy || Removed) return;
        busy = true;
        close.Enabled = cancelRemoval.Enabled = confirmRemoval.Enabled = false;
        title.Text = "正在卸载";
        hint.Text = "正在移除应用程序和快捷方式。";
        try {
            string result = await Task.Run(delegate {
                var s = Store.Installed(removalRoot);
                bool links = false;
                if (!s.Exclusive(delegate { links = Maintenance.Uninstall(s); })) return "running";
                return links ? "done" : "links";
            });
            SetRemovalPage(result);
        } catch (Exception) { SetRemovalPage("error"); }
    }
}
