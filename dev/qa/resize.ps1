param([Parameter(Mandatory)][string]$Executable,[int]$DeltaX,[int]$DeltaY)
$ErrorActionPreference = 'Stop'
Add-Type @'
using System;
using System.Runtime.InteropServices;
public class QaWindow {
  [StructLayout(LayoutKind.Sequential)] public struct Rect { public int left,top,right,bottom; }
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out Rect r);
  [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int w, int hgt, uint flags);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr ctx);
}
'@
[void][QaWindow]::SetProcessDpiAwarenessContext([IntPtr](-4))
$candidate = [IO.Path]::GetFullPath($Executable)
$active = @(Get-Process -Name ([IO.Path]::GetFileNameWithoutExtension($candidate)) | Where-Object { $_.Path -eq $candidate -and $_.MainWindowHandle -ne 0 })
if ($active.Count -ne 1) { throw 'Expected exactly one staged application window' }
$handle = $active[0].MainWindowHandle
$rect = New-Object QaWindow+Rect
if (-not [QaWindow]::GetWindowRect($handle,[ref]$rect)) { throw 'Cannot read native window bounds' }
$ok = [QaWindow]::SetWindowPos($handle,[IntPtr]::Zero,$rect.left,$rect.top,$rect.right-$rect.left+$DeltaX,$rect.bottom-$rect.top+$DeltaY,0x0016)
if (-not $ok) { throw 'Cannot resize native window' }
