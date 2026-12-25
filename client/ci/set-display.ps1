param([int]$Width = 1920, [int]$Height = 1080, [switch]$ShowOnly)

$ErrorActionPreference = 'Stop'

Add-Type -TypeDefinition @"
using System.Runtime.InteropServices;

public static class Display {
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    public struct Mode {
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string DeviceName;
        public ushort SpecVersion;
        public ushort DriverVersion;
        public ushort Size;
        public ushort DriverExtra;
        public uint Fields;
        public int PositionX;
        public int PositionY;
        public uint Orientation;
        public uint FixedOutput;
        public short Color;
        public short Duplex;
        public short YResolution;
        public short TrueType;
        public short Collate;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string FormName;
        public ushort LogPixels;
        public uint BitsPerPixel;
        public uint Width;
        public uint Height;
        public uint Flags;
        public uint Frequency;
        public uint IcmMethod;
        public uint IcmIntent;
        public uint MediaType;
        public uint DitherType;
        public uint Reserved1;
        public uint Reserved2;
        public uint PanningWidth;
        public uint PanningHeight;
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern bool EnumDisplaySettings(string device, int index, ref Mode mode);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern int ChangeDisplaySettings(ref Mode mode, uint flags);

    public static Mode Read(int index, out bool found) {
        Mode mode = new Mode();
        mode.Size = (ushort) Marshal.SizeOf(typeof(Mode));
        found = EnumDisplaySettings(null, index, ref mode);
        return mode;
    }
}
"@

$found = $false
$current = [Display]::Read(-1, [ref]$found)
Write-Output "display before: $($current.Width)x$($current.Height)"

$offered = New-Object System.Collections.Generic.HashSet[string]
for ($index = 0; ; $index++) {
    $mode = [Display]::Read($index, [ref]$found)
    if (-not $found) { break }
    [void]$offered.Add("$($mode.Width)x$($mode.Height)")
}
Write-Output "display offers: $($offered -join ' ')"
if ($ShowOnly) { exit 0 }

$current.Width = $Width
$current.Height = $Height
$current.Fields = 0x180000
$result = [Display]::ChangeDisplaySettings([ref]$current, 0)

$after = [Display]::Read(-1, [ref]$found)
Write-Output "display after: $($after.Width)x$($after.Height), result $result"
if ($after.Width -ne $Width -or $after.Height -ne $Height) { exit 1 }
