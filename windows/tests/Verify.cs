using System;
using System.IO;
using System.Reflection;
using System.Threading;
using System.Diagnostics;
using System.Windows.Forms;
using System.Drawing;

// Exercise the real Extract/Apply/Remove methods without writing shell or registry entries.
static class Verify {
    static object Call(Type type, object target, string name, params object[] args) {
        return type.GetMethod(name, BindingFlags.NonPublic|BindingFlags.Public|
            BindingFlags.Instance|BindingFlags.Static).Invoke(target,args);
    }
    static void CheckLinks(Assembly setup,string root) {
        var preview = setup.GetType("Preview");
        string name = (string)preview.GetField("Name").GetRawConstantValue();
        string local = Path.GetFullPath("links");
        Directory.CreateDirectory(local);
        string file = Path.Combine(local,name + ".lnk");
        string fallback = Path.Combine(local,name + " (Windows).lnk");
        foreach (bool collision in new[]{false,true}) {
            if (collision) File.WriteAllText(file,"foreign");
            for (int i=0;i<2;i++)
                if (!(bool)Call(preview,null,"Link",local,root,true)) throw new Exception("link creation");
            if (!File.Exists(collision ? fallback : file)) throw new Exception("link missing");
            Call(preview,null,"Link",local,root,false);
            if (File.Exists(fallback) || (collision ? File.ReadAllText(file)!="foreign" : File.Exists(file)))
                throw new Exception("link cleanup");
        }
    }

    // Use the packaged launcher with a window-only stand-in, never the user's player or profile.
    static void CheckActivation(Assembly setup,string root) {
        var preview = setup.GetType("Preview");
        string launcher = (string)preview.GetField("Launcher").GetRawConstantValue();
        string id = Guid.NewGuid().ToString("N");
        string test = Path.GetFullPath("activation");
        string dir = Path.Combine(test,@"versions\101");
        Directory.CreateDirectory(dir);
        Directory.CreateDirectory(Path.Combine(test,"data"));
        File.WriteAllText(Path.Combine(test,@"data\state.json"),
            "{\"current\":101,\"previous\":0,\"until\":0,\"blocked\":0,\"id\":\""+id+"\"}");
        File.Copy(Path.Combine(root,launcher),Path.Combine(test,launcher));
        Call(preview,null,"Link",test,test,true);
        string link = Directory.GetFiles(test,"*.lnk")[0];
        using(var gate = new EventWaitHandle(false,EventResetMode.ManualReset,@"Local\NativeDesktop."+id)) {
            foreach(bool match in new[]{false,true}) {
                string player = Path.Combine(match ? dir : test,"Player.exe");
                File.Copy(Assembly.GetExecutingAssembly().Location,player);
                using(var p = Process.Start(new ProcessStartInfo(player,"window "+match+" \""+link+"\"") {
                    UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,RedirectStandardError=true })) {
                    if(!p.WaitForExit(16000)) throw new Exception("shortcut test timeout");
                    if(p.ExitCode!=0) throw new Exception("shortcut activation "+match+" "+p.StandardError.ReadToEnd());
                    Console.Write(p.StandardOutput.ReadToEnd());
                }
            }
        }
        if(File.Exists(Path.Combine(test,@"data\runtime.json"))) throw new Exception("duplicate launch counted");
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    static extern bool IsIconic(IntPtr hwnd);
    [System.Runtime.InteropServices.DllImport("user32.dll")]
    static extern bool IsZoomed(IntPtr hwnd);
    [System.Runtime.InteropServices.DllImport("user32.dll")]
    static extern IntPtr GetForegroundWindow();

    static void CheckWindow(bool match,string link) {
        using(var form = new Form { Opacity=0,StartPosition=FormStartPosition.Manual,Location=new Point(-20000,-20000) })
        using(var cover = new Form { Opacity=0,StartPosition=FormStartPosition.Manual,Location=new Point(-20000,-20000),
                                     FormBorderStyle=FormBorderStyle.FixedToolWindow,ShowInTaskbar=false }) {
            form.Show();
            var hwnd = form.Handle;
            var cases = match ? new[]{"normal","maximized","covered"} : new[]{"normal","maximized"};
            foreach(var scenario in cases) {
                bool minimize=scenario!="covered";
                bool maximized=scenario=="maximized";
                form.WindowState=maximized ? FormWindowState.Maximized : FormWindowState.Normal;
                if(minimize) form.WindowState=FormWindowState.Minimized;
                else {
                    cover.Show();
                    cover.Activate();
                }
                Application.DoEvents();
                if(IsIconic(hwnd)!=minimize || (!minimize && GetForegroundWindow()!=cover.Handle))
                    throw new Exception("shortcut precondition "+scenario+" minimized="+IsIconic(hwnd)+
                                        " cover="+(GetForegroundWindow()==cover.Handle));
                using(var entry = Process.Start(new ProcessStartInfo(link) { UseShellExecute=true })) {
                    var time = Stopwatch.StartNew();
                    do {
                        Application.DoEvents();
                        Thread.Sleep(10);
                        if(time.ElapsedMilliseconds>4000) throw new Exception("shortcut timeout "+scenario);
                    } while(!entry.HasExited || (match && (IsIconic(hwnd) || GetForegroundWindow()!=hwnd)));
                    Application.DoEvents();
                    if(entry.ExitCode!=0 || hwnd!=form.Handle || IsIconic(hwnd)==match ||
                       (match && IsZoomed(hwnd)!=maximized) || (GetForegroundWindow()==hwnd)!=match)
                        throw new Exception("unexpected window or focus "+scenario+" match="+match);
                    Console.WriteLine("Shortcut {0}, path match={1}, state and foreground verified",scenario,match);
                }
                cover.Hide();
            }
        }
    }

    static float ExpectedScale(Form form, int dpi) {
        var type = form.GetType();
        if (type.Name == "Setup") type = type.BaseType;
        var area = Screen.FromPoint(Cursor.Position).WorkingArea.Size;
        float scale = (float)Call(type,null,"FitScale",(float)dpi,area);
        if (scale > dpi/96f || 648*scale > area.Width || 450*scale > area.Height ||
            (648*dpi/96f <= area.Width && 450*dpi/96f <= area.Height && scale != dpi/96f))
            throw new Exception("unexpected wizard scale "+scale);
        return scale;
    }
    static void CheckWizard(Assembly setup) {
        var wizard = setup.GetType("WizardForm",true);
        if ((float)Call(wizard,null,"FitScale",192f,new Size(1024,728)) != 1.5f ||
            (float)Call(wizard,null,"FitScale",240f,new Size(1920,1080)) != 2.25f)
            throw new Exception("wizard exceeds available desktop");
        var type = setup.GetType("Setup",true);
        foreach (int dpi in new[]{96,120,144,192,240}) {
            using (var form = (Form)Activator.CreateInstance(type, BindingFlags.NonPublic|BindingFlags.Instance,
                                                              null,new object[]{(float)dpi},null)) {
                Button close = null;
                foreach (Control c in form.Controls) {
                    if (!form.ClientRectangle.Contains(c.Bounds)) throw new Exception("wizard bounds");
                    if (c.AccessibleName == "关闭") close = c as Button;
                }
                if (close == null || close.Width != 32*ExpectedScale(form,dpi) || close.Height != close.Width ||
                    close.Top != form.ClientSize.Width-close.Right)
                    throw new Exception("wizard close alignment");
                Call(type,form,"ShowProgress",58,"…");
                if (close.Enabled) throw new Exception("close during installation");
                Call(type,form,"EndProgress",false,false);
                if (!close.Enabled) throw new Exception("close after failure");
            }
        }
    }

    static Form Page(Type type,int dpi) {
        var f = (Form)Activator.CreateInstance(type,BindingFlags.NonPublic|BindingFlags.Instance,
                                              null,new object[]{(float)dpi},null);
        f.TopLevel = false;
        f.ShowInTaskbar = false;
        f.Show();
        return f;
    }
    static Button Find(Form f,string text) {
        foreach (Control c in f.Controls)
            if (c.Visible && c is Button && c.Text == text) return (Button)c;
        throw new Exception("missing action "+text);
    }
    static void CheckPage(Form form,int dpi,string page) {
        float scale = ExpectedScale(form,dpi);
        if (form.ClientSize != new Size((int)Math.Round(648*scale),(int)Math.Round(450*scale)))
            throw new Exception("wrong wizard size "+dpi+" "+form.ClientSize);
        foreach (Control c in form.Controls) {
            if (!c.Visible) continue;
            if (!form.ClientRectangle.Contains(c.Bounds)) throw new Exception("outside wizard "+c.Text);
            if (c is Button && c.Text != "×") {
                var size = TextRenderer.MeasureText(c.Text,c.Font);
                if (size.Width > c.Width || size.Height > c.Height) throw new Exception("clipped "+c.Text);
                foreach (Control b in form.Controls)
                    if (b!=c && b.Visible && b.Bounds.IntersectsWith(c.Bounds))
                        throw new Exception("overlapping "+c.Text);
            }
        }
        string path = Environment.GetEnvironmentVariable("ND_WIZARD_PREVIEW");
        if (dpi != 144 || String.IsNullOrEmpty(path)) return;
        using (var bmp = new Bitmap(form.Width,form.Height)) {
            form.DrawToBitmap(bmp,form.ClientRectangle);
            bmp.Save(Path.Combine(path,page+".png"),System.Drawing.Imaging.ImageFormat.Png);
        }
    }
    static void CheckDialog(Assembly helper,string root) {
        var type = helper.GetType("WizardForm",true);
        foreach (int dpi in new[]{96,120,144,192,240}) {
            using (var form = Page(type,dpi)) {
                Call(type,form,"BeginRemoval",root,null);
                foreach (string page in new[]{"confirm","running","error","done"}) {
                    Call(type,form,"SetRemovalPage",page);
                    CheckPage(form,dpi,page);
                    if (page == "confirm") {
                        var caption = (Label)type.GetField("caption",BindingFlags.Instance|BindingFlags.NonPublic).GetValue(form);
                        caption.Text = new string('文',120);
                        if (caption.GetPreferredSize(new Size(caption.Width,0)).Height > caption.Height)
                            throw new Exception("clipped long uninstall hint");
                    }
                    if (form.AcceptButton != form.CancelButton ||
                        form.AcceptButton != Find(form,page=="done" ? "关闭" : "取消"))
                        throw new Exception("unsafe uninstall default");
                }
            }
        }
    }
    static void CheckInstalled(Assembly setup,string root,bool update) {
        var type = setup.GetType("Setup",true);
        foreach (int dpi in new[]{96,120,144,192,240}) {
            using (var form = Page(type,dpi)) {
                Call(type,form,"ShowInstalled",root);
                var action = (Button)form.AcceptButton;
                if (!action.Text.StartsWith(update ? "更新到 " : "打开 ")) throw new Exception("wrong version action "+action.Text);
                CheckPage(form,dpi,update ? "upgrade" : "installed");
                Find(form,"卸载").PerformClick();
                if (form.AcceptButton != Find(form,"取消")) throw new Exception("cancel not default");
                CheckPage(form,dpi,"from-setup");
                Find(form,"取消").PerformClick();
                if (action != form.AcceptButton || !action.Visible || !File.Exists(Path.Combine(root,"Maintenance.exe")))
                    throw new Exception("failed to return to installed page");
            }
        }
    }
    static Button WaitForAction(Form form,string text) {
        var timer = Stopwatch.StartNew();
        while (timer.ElapsedMilliseconds < 8000) {
            Application.DoEvents();
            foreach (Control c in form.Controls)
                if (c.Visible && c.Enabled && c is Button && c.Text == text) return (Button)c;
            Thread.Sleep(10);
        }
        throw new Exception("timeout waiting for "+text);
    }

    static void CheckRetry(Assembly setup,string root) {
        var type = setup.GetType("Setup",true);
        var s = Call(setup.GetType("Store"),null,"Installed",root);
        var gate = (string)s.GetType().GetProperty("Gate").GetValue(s,null);
        using (var form = Page(type,144)) {
            Call(type,form,"ShowInstalled",root);
            Find(form,"卸载").PerformClick();
            using (var guard = new EventWaitHandle(false,EventResetMode.ManualReset,gate)) {
                Find(form,"确认卸载").PerformClick();
                WaitForAction(form,"重试");
                if (!File.Exists(Path.Combine(root,"Example.exe"))) throw new Exception("removed while running");
            }
            Find(form,"重试").PerformClick();
            WaitForAction(form,"关闭");
            if (File.Exists(Path.Combine(root,"Maintenance.exe"))) throw new Exception("helper left behind");
        }
    }

    [STAThread]
    static int Main(string[] args) {
        try {
            string root = Path.GetFullPath("install");
            if (!Path.GetFileName(Environment.CurrentDirectory).StartsWith("NDVerify")) return 2;
            if (args[0]=="window") {
                CheckWindow(bool.Parse(args[1]),args[2]);
            } else if (args[0]=="extract") {
                var setup = Assembly.LoadFile(Path.GetFullPath(args.Length==2 ? args[1] : @"out\Example-Setup-x64.exe"));
                CheckWizard(setup);
                Call(setup.GetType("Setup"),null,"Extract",root,new Action<int,string>((i,t)=>{}));
                CheckLinks(setup,root);
                CheckActivation(setup,root);
                Console.WriteLine("PASS shortcut restore, maximized state, covered window, foreground, other path, unchanged health");
                CheckInstalled(setup,root,false);
            } else if (args[0]=="retry") {
                CheckRetry(Assembly.LoadFile(Path.GetFullPath(@"out\Example-Setup-x64.exe")),root);
            } else if (args[0]=="upgrade" || args[0]=="blocked") {
                var setup = Assembly.LoadFile(Path.GetFullPath(args[1]));
                bool upgrade = args[0]=="upgrade";
                CheckInstalled(setup,root,upgrade);
                if (upgrade) {
                    var type = setup.GetType("Setup",true);
                    using (var form = Page(type,144)) {
                        Call(type,form,"ShowInstalled",root);
                        ((Button)form.AcceptButton).PerformClick();
                        var timer = Stopwatch.StartNew();
                        while (!form.IsDisposed && form.Visible) {
                            Application.DoEvents();
                            if (timer.ElapsedMilliseconds > 35000) throw new Exception("upgrade did not close");
                            Thread.Sleep(10);
                        }
                    }
                } else {
                    try { Call(setup.GetType("Setup"),null,"UpdateInstalled",root,null); }
                    catch (TargetInvocationException ex) { if (ex.InnerException is InvalidDataException) return 0; throw; }
                    throw new Exception("blocked/downgrade accepted");
                }
            } else {
                var a = Assembly.LoadFile(Path.Combine(root,"Maintenance.exe"));
                var store = a.GetType("Store");
                var m = a.GetType("Maintenance");
                var s = Activator.CreateInstance(store,root);
                Call(store,s,"Load");
                if(args[0]=="apply") Call(m,null,"Apply",s,int.Parse(args[1]),args[2]);
                else if(args[0]=="remove") {
                    CheckDialog(a,root);
                    Call(m,null,"Remove",s);
                    Call(m,null,"RemoveState",s);
                } else return 2;
            }
            return 0;
        } catch(Exception e) {
            Console.Error.WriteLine(e.GetBaseException());
            return 1;
        }
    }
}
