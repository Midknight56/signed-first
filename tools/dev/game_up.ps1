# Prints one line per game or full screen window that is open now, and exits 1 if there is one, else 0.
# A run that opens a window, or a whole test gate, checks this first and waits while a game is up.
# -Ignore takes process names to leave out (only for the check's own control test).
param([string[]]$Ignore = @())
$ErrorActionPreference = 'SilentlyContinue'
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class GameUpWin {
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
}
'@
Add-Type -AssemblyName System.Windows.Forms
$screens = [System.Windows.Forms.Screen]::AllScreens | ForEach-Object { $_.Bounds }
$skip = 'explorer', 'ApplicationFrameHost', 'SystemSettings', 'TextInputHost', 'ShellExperienceHost', 'SearchHost', 'StartMenuExperienceHost', 'LockApp'
$hits = @()
foreach ($p in Get-Process | Where-Object { $_.MainWindowHandle -ne 0 }) {
  if ($skip -contains $p.Name -or $Ignore -contains $p.Name) { continue }
  $why = $null
  if ($p.Name -match '-Shipping$|-Win64-|Win64-Shipping') { $why = 'game build name' }
  elseif ($p.Path -match '\\steamapps\\common\\|\\Epic Games\\(?!Launcher)|\\XboxGames\\|\\Riot Games\\') { $why = 'game folder' }
  elseif (-not [GameUpWin]::IsIconic($p.MainWindowHandle)) {
    $r = New-Object GameUpWin+RECT
    if ([GameUpWin]::GetWindowRect($p.MainWindowHandle, [ref]$r)) {
      foreach ($s in $screens) {
        if ($r.L -le $s.Left -and $r.T -le $s.Top -and $r.R -ge $s.Right -and $r.B -ge $s.Bottom) { $why = 'full screen'; break }
      }
    }
  }
  if ($why) { $hits += "{0} (pid {1}): {2}, title '{3}'" -f $p.Name, $p.Id, $why, $p.MainWindowTitle }
}
if ($hits.Count) { $hits | ForEach-Object { Write-Output "GAME UP: $_" }; exit 1 }
Write-Output 'no game or full screen window'
exit 0
