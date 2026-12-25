using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;

class Artwork {
    static void Main(string[] args) {
        using (var source = Image.FromFile(args[0]))
        using (var file = new BinaryWriter(File.Create("music.ico"))) {
            file.Write((short)0); file.Write((short)1); file.Write((short)5);
            int offset = 6 + 5 * 16;
            foreach (int size in new[] {16, 32, 48, 64, 128}) {
                using (var bitmap = new Bitmap(size, size))
                using (var g = Graphics.FromImage(bitmap))
                using (var png = new MemoryStream())
                {
                    g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    g.DrawImage(source, new Rectangle(0,0,size,size));
                    bitmap.Save(png, ImageFormat.Png);
                    long start = file.BaseStream.Position;
                    file.Write((byte)size); file.Write((byte)size); file.Write((short)0);
                    file.Write((short)1); file.Write((short)32); file.Write((int)png.Length); file.Write(offset);
                    file.BaseStream.Position = offset; file.Write(png.ToArray());
                    offset += (int)png.Length;
                    file.BaseStream.Position = start + 16;
                }
            }
        }
    }
}
