# Prints one line per game or full screen window that is open now, and exits 1 if there is one, else 0.
# A whole gate, or any run that opens a browser, calls this first (holdIfGameUp in _common.mjs) and stops with
# exit 3 "NOT RUN: game up" while a game is open. From signed-first tools/dev/game_up.ps1 (eaa9f12); here a game
# build name counts even with no window. -Ignore takes process names to leave out (only for a control test).
param([string[]]$Ignore = @())
# With -File a list comes in as one string 'a,b': split it.
$Ignore = @($Ignore | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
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
# Epic's overlay helper is named like a game build and can outlive the game; the game itself still counts.
$skip += 'EOSOverlayRenderer-Win64-Shipping'
$hits = @()
foreach ($p in Get-Process) {
  if ($skip -contains $p.Name -or $Ignore -contains $p.Name) { continue }
  $why = $null
  if ($p.Name -match '-Shipping$|-Win64-|Win64-Shipping') { $why = 'game build name' }
  elseif ($p.MainWindowHandle -eq 0) { continue }
  elseif ($p.Path -match '\steamapps\common\|\Epic Games\(?!Launcher)|\XboxGames\|\Riot Games\') { $why = 'game folder' }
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
