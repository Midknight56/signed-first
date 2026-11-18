# focus_log.ps1: writes which window is in front, every 250 ms, plus every foreground change the moment it happens
# (a WinEvent hook, so a flash shorter than one sample is still caught). Used by chrome_side.mjs --prove.
# Lines: <ms since start>|<kind sample or event>|<pid>|<process name>|<window x>|<window title>
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File focus_log.ps1 -Out log.txt -Seconds 60 [-StopFile stop.txt]
param([Parameter(Mandatory = $true)][string]$Out, [int]$Seconds = 60, [int]$Ms = 250, [string]$StopFile = '')
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
public static class FocusLog {
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [StructLayout(LayoutKind.Sequential)] public struct MSG { public IntPtr h; public uint m; public IntPtr w, l; public uint t; public int x, y; }
  public delegate void WinEventProc(IntPtr hook, uint ev, IntPtr hwnd, int obj, int child, uint thread, uint time);
  [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern IntPtr SetWinEventHook(uint min, uint max, IntPtr mod, WinEventProc p, uint pid, uint tid, uint flags);
  [DllImport("user32.dll")] static extern bool UnhookWinEvent(IntPtr h);
  [DllImport("user32.dll")] static extern bool PeekMessage(out MSG m, IntPtr h, uint a, uint b, uint remove);
  [DllImport("user32.dll")] static extern bool TranslateMessage(ref MSG m);
  [DllImport("user32.dll")] static extern IntPtr DispatchMessage(ref MSG m);
  static StreamWriter w; static Stopwatch sw; static WinEventProc keep;
  static void Line(string kind, IntPtr h) {
    uint pid; GetWindowThreadProcessId(h, out pid);
    string name = "?"; try { name = Process.GetProcessById((int)pid).ProcessName; } catch { }
    RECT r; int x = GetWindowRect(h, out r) ? r.L : 0;
    var sb = new StringBuilder(200); GetWindowText(h, sb, 200);
    w.WriteLine(sw.ElapsedMilliseconds + "|" + kind + "|" + pid + "|" + name + "|" + x + "|" + sb.ToString().Replace("|", "/"));
    w.Flush();
  }
  public static void Run(string outPath, int seconds, int ms, string stopFile) {
    w = new StreamWriter(outPath, false, new UTF8Encoding(false)); sw = Stopwatch.StartNew();
    keep = (hook, ev, hwnd, obj, child, thread, time) => Line("event", hwnd);
    IntPtr hk = SetWinEventHook(3, 3, IntPtr.Zero, keep, 0, 0, 0); // EVENT_SYSTEM_FOREGROUND, out of context
    long next = 0; MSG m;
    while (sw.ElapsedMilliseconds < seconds * 1000L) {
      while (PeekMessage(out m, IntPtr.Zero, 0, 0, 1)) { TranslateMessage(ref m); DispatchMessage(ref m); }
      if (sw.ElapsedMilliseconds >= next) { Line("sample", GetForegroundWindow()); next += ms; }
      if (stopFile.Length > 0 && File.Exists(stopFile)) break;
      System.Threading.Thread.Sleep(15);
    }
    UnhookWinEvent(hk); w.Close();
  }
}
'@
[FocusLog]::Run($Out, $Seconds, $Ms, $StopFile)
