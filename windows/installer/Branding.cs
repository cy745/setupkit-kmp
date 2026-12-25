using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Reflection;
using System.Windows.Forms;

static partial class Preview {
    // Optional banner resource embedded in the running assembly. When absent the wizard paints a
    // neutral cover from its application icon, name and edition. No product artwork is drawn here.
    const string BannerName = "banner.png";

    public static Color AccentColor() {
        var hex = (AccentHex ?? "").TrimStart('#');
        if (hex.Length == 6)
            try {
                return Color.FromArgb(Convert.ToInt32(hex, 16) | unchecked((int)0xFF000000));
            } catch (FormatException) {}
        return Color.FromArgb(2, 112, 99);
    }

    public static Image LoadBanner(Assembly assembly) {
        try {
            using (var stream = assembly.GetManifestResourceStream(BannerName)) {
                if (stream == null) return null;
                using (var copy = new MemoryStream()) {
                    stream.CopyTo(copy);
                    copy.Position = 0;
                    // Copy so the bitmap owns no reference to the manifest stream.
                    using (var source = Image.FromStream(copy)) return new Bitmap(source);
                }
            }
        } catch (Exception) { return null; } // Unsupported or corrupt image: use the default cover.
    }

    internal static Color ActionColor() {
        var color = AccentColor();
        return color.GetBrightness() < 0.55f ? Blend(color, 0.55f) : color;
    }

    internal static Font Fit(Graphics g, string text, float maxWidth, float size, float minSize, FontStyle style) {
        while (size > minSize) {
            var f = new Font("Microsoft YaHei UI", size, style, GraphicsUnit.Pixel);
            if (g.MeasureString(text, f).Width <= maxWidth) return f;
            f.Dispose();
            size -= 1f;
        }
        return new Font("Microsoft YaHei UI", minSize, style, GraphicsUnit.Pixel);
    }

    internal static Color Blend(Color c, float white) {
        return Color.FromArgb(255,
            (int)Math.Round(c.R + (255 - c.R) * white),
            (int)Math.Round(c.G + (255 - c.G) * white),
            (int)Math.Round(c.B + (255 - c.B) * white));
    }
}

partial class WizardForm : Form {
    protected readonly float scale;
    protected int Px(int value) { return (int)Math.Round(value * scale); }

    internal static float SystemDpi() {
        using (var g = Graphics.FromHwnd(IntPtr.Zero)) return g.DpiX;
    }

    protected static readonly Color Accent = Preview.ActionColor();
    protected static readonly Color Muted = Color.FromArgb(180,192,196);
    protected static readonly Color Field = Color.FromArgb(34,42,44);
    protected static readonly Color Track = Color.FromArgb(48,57,60);
    readonly Image banner;
    readonly Icon appIcon;
    protected readonly Font heading, bold;
    protected readonly Label title, hint, caption;
    protected readonly ActionButton close;
    protected bool busy;
    protected static readonly Color Ink = Color.FromArgb(7,55,62);
    protected static readonly Color Red = Color.FromArgb(68,44,43);
    protected static readonly Color RedInk = Color.FromArgb(255,183,174);

    protected Rectangle Box(int x, int y, int w, int h) {
        return new Rectangle(Px(x), Px(y), Px(x+w)-Px(x), Px(y+h)-Px(y));
    }

    protected T Put<T>(T c, int x, int y, int w, int h) where T : Control {
        c.Bounds = Box(x,y,w,h);
        Controls.Add(c);
        return c;
    }

    protected Label Line(string text, int y, int h, Font font, Color color) {
        return Put(new Label { Text = text, ForeColor = color, AutoEllipsis = true,
            UseMnemonic = false, Font = font, TextAlign = ContentAlignment.MiddleLeft },258,y,354,h);
    }

    // WinForms can clamp the window without resizing its controls on small displays.
    internal static float FitScale(float dpi, Size area) {
        float limit = Math.Min(area.Width / 648f, area.Height / 450f);
        return Math.Min(dpi / 96f, limit < 1 ? limit : (float)Math.Floor(limit * 4) / 4);
    }

    internal WizardForm(float dpi) {
        // One scale for fonts, layout and painting. The manifest opts into system DPI awareness.
        scale = FitScale(dpi, Screen.FromPoint(Cursor.Position).WorkingArea.Size);
        AutoScaleMode = AutoScaleMode.None;
        FormBorderStyle = FormBorderStyle.None;
        StartPosition = FormStartPosition.CenterScreen;
        Text = Preview.Name;
        DoubleBuffered = true;
        ForeColor = Color.FromArgb(227,235,237);
        Font = new Font("Microsoft YaHei UI", Px(14), FontStyle.Regular, GraphicsUnit.Pixel);
        BackColor = Color.FromArgb(15,19,20);
        ClientSize = new Size(Px(648),Px(450));
        using (var path = Rounded(ClientRectangle,Px(15))) Region = new Region(path);
        appIcon = Icon.ExtractAssociatedIcon(typeof(WizardForm).Assembly.Location);
        if (appIcon != null) Icon = appIcon;
        banner = Preview.LoadBanner(Assembly.GetExecutingAssembly());
        heading = new Font(Font.FontFamily,Px(24),FontStyle.Bold,GraphicsUnit.Pixel);
        bold = new Font(Font.FontFamily,Px(14),FontStyle.Bold,GraphicsUnit.Pixel);
        title = Line("",67,36,heading,ForeColor);
        hint = Line("",112,60,Font,Muted);
        hint.TextAlign = ContentAlignment.TopLeft;
        caption = Line("",178,25,bold,ForeColor);
        close = Put(new ActionButton("×",DialogResult.Cancel,BackColor,Muted)
            { AccessibleName = "关闭", Font = heading },608,8,32,32);
        close.Click += delegate { Close(); };
        FormClosing += delegate(object sender, FormClosingEventArgs e) { if (busy) e.Cancel = true; };
    }

    void PaintCover(Graphics g) {
        var rect = Box(4,4,222,442);
        var state = g.Save();
        using (var path = Rounded(rect,Px(11))) g.SetClip(path);
        if (banner != null) {
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            float ratio = Math.Min((float)rect.Width/banner.Width,(float)rect.Height/banner.Height);
            float w = banner.Width*ratio, h = banner.Height*ratio;
            g.DrawImage(banner,rect.Left+(rect.Width-w)/2,rect.Top+(rect.Height-h)/2,w,h);
        } else {
            using (var fill = new SolidBrush(Field)) g.FillRectangle(fill,rect);
            if (appIcon != null) g.DrawIcon(appIcon,Box(83,146,64,64));
            var flags = TextFormatFlags.HorizontalCenter | TextFormatFlags.EndEllipsis |
                TextFormatFlags.NoPrefix | TextFormatFlags.SingleLine;
            using (var name = Preview.Fit(g,Preview.Name,Px(198),Px(24),Px(14),FontStyle.Bold))
                TextRenderer.DrawText(g,Preview.Name,name,Box(12,230,206,38),ForeColor,flags);
            TextRenderer.DrawText(g,Preview.Edition,Font,Box(12,270,206,30),Muted,flags);
        }
        g.Restore(state);
    }

    protected static void CheckMark(Graphics g, Color color, int x, int y, int size) {
        using (var pen = new Pen(color,size/11f))
            g.DrawLines(pen,new[] {new PointF(x+size*.2f,y+size*.5f), new PointF(x+size*.42f,y+size*.7f),
                new PointF(x+size*.8f,y+size*.31f)});
    }

    protected override void OnPaint(PaintEventArgs e) {
        base.OnPaint(e);
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        using (var path = Rounded(new Rectangle(0,0,Width-1,Height-1),Px(15)))
        using (var edge = new Pen(Color.FromArgb(57,65,66),scale)) g.DrawPath(edge,path);
        PaintCover(g);
        if (showNotice) PaintMark(g,false);
    }

    protected bool showNotice;
    protected void PaintMark(Graphics g, bool warning) {
        using (var pen = new Pen(warning ? Color.SandyBrown : Accent,1.6f*scale)) {
            g.DrawEllipse(pen,Box(263,215,16,16));
            if (warning) {
                g.DrawLine(pen,Px(271),Px(219),Px(271),Px(224));
                g.DrawLine(pen,Px(271),Px(226),Px(271),Px(227));
            } else CheckMark(g,Accent,Px(263),Px(215),Px(16));
        }
    }

    protected override void Dispose(bool disposing) {
        if (disposing) {
            if (banner != null) banner.Dispose();
            if (appIcon != null) appIcon.Dispose();
            heading.Dispose();
            bold.Dispose();
            Font.Dispose();
        }
        base.Dispose(disposing);
    }

    protected static GraphicsPath Rounded(Rectangle bounds, int radius) {
        int d = radius * 2;
        var path = new GraphicsPath();
        path.AddArc(bounds.Left, bounds.Top, d, d, 180, 90);
        path.AddArc(bounds.Right-d, bounds.Top, d, d, 270, 90);
        path.AddArc(bounds.Right-d, bounds.Bottom-d, d, d, 0, 90);
        path.AddArc(bounds.Left, bounds.Bottom-d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }

    protected override void WndProc(ref Message m) {
        base.WndProc(ref m);
        // Drag from the custom title bar, leaving the close button to handle its own clicks.
        if (m.Msg == 0x84 && m.Result == (IntPtr)1 && PointToClient(Cursor.Position).Y < Px(56))
            m.Result = (IntPtr)2;
    }

    protected sealed class ActionButton : Button {
        public bool Play { get; set; }
        public ActionButton(string text, DialogResult result, Color fill, Color ink) {
            Text = text;
            DialogResult = result;
            BackColor = fill;
            ForeColor = ink;
            FlatStyle = FlatStyle.Flat;
            Cursor = Cursors.Hand;
            UseMnemonic = false;
        }

        protected override void OnPaint(PaintEventArgs e) {
            var g = e.Graphics;
            g.Clear(Parent.BackColor);
            g.SmoothingMode = SmoothingMode.AntiAlias;
            bool hover = Enabled && ClientRectangle.Contains(PointToClient(Cursor.Position));
            using (var path = Rounded(ClientRectangle, Height/2))
            using (var fill = new SolidBrush(hover ? Preview.Blend(BackColor, 0.1f) : BackColor))
                g.FillPath(fill, path);
            if (Text == "×") {
                float center = (Width - 1) / 2f, half = Width * 4.5f / 32f;
                using (var pen = new Pen(ForeColor, Width * 1.6f / 32f)) {
                    g.DrawLine(pen,center-half,center-half,center+half,center+half);
                    g.DrawLine(pen,center-half,center+half,center+half,center-half);
                }
            } else {
                var label = ClientRectangle;
                if (Play) {
                    int unit = Height / 10;
                    int x = 4 * unit, y = Height / 2;
                    using (var ink = new SolidBrush(ForeColor))
                        g.FillPolygon(ink, new[] {new Point(x,y-3*unit/2), new Point(x+2*unit,y), new Point(x,y+3*unit/2)});
                    label.X += 7 * unit;
                    label.Width -= 9 * unit;
                }
                TextRenderer.DrawText(g, Text, Font, label, ForeColor,
                    TextFormatFlags.NoPrefix | TextFormatFlags.EndEllipsis |
                    TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
            }
            if (Focused && ShowFocusCues)
                ControlPaint.DrawFocusRectangle(g, Rectangle.Inflate(ClientRectangle, -Height/4, -Height/5), ForeColor, BackColor);
        }
    }
}
