using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Windows.Automation;

namespace TestThisPuppy.DesktopRunner;

internal static class Program
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNameCaseInsensitive = true,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    private static int Main(string[] args)
    {
        if (args.Length != 2)
        {
            Console.Error.WriteLine("Usage: TestThisPuppy.DesktopRunner <scenario.json> <results.json>");
            return 2;
        }

        try
        {
            return RunScenario(Path.GetFullPath(args[0]), Path.GetFullPath(args[1]));
        }
        catch (Exception exception)
        {
            Console.Error.WriteLine(exception);
            return 1;
        }
    }

    private static int RunScenario(string scenarioPath, string resultsPath)
    {
        var scenario = JsonSerializer.Deserialize<DesktopScenario>(File.ReadAllText(scenarioPath), JsonOptions)
            ?? throw new InvalidDataException("The desktop scenario is empty or invalid JSON.");
        if (string.IsNullOrWhiteSpace(scenario.Executable))
            throw new InvalidDataException("Scenario executable is required.");
        if (scenario.Steps.Count == 0)
            throw new InvalidDataException("Scenario must contain at least one step.");

        var scenarioFolder = Path.GetDirectoryName(scenarioPath)!;
        var executable = Path.IsPathRooted(scenario.Executable)
            ? Path.GetFullPath(scenario.Executable)
            : Path.GetFullPath(Path.Combine(scenarioFolder, scenario.Executable));
        if (!File.Exists(executable))
            throw new FileNotFoundException("The target executable does not exist.", executable);

        var startedAt = DateTimeOffset.UtcNow;
        var results = new List<StepResult>();
        Process? process = null;
        string? isolatedLocalAppData = null;
        try
        {
            var startInfo = new ProcessStartInfo(executable)
            {
                UseShellExecute = false,
                WorkingDirectory = string.IsNullOrWhiteSpace(scenario.WorkingDirectory)
                    ? Path.GetDirectoryName(executable)!
                    : Path.IsPathRooted(scenario.WorkingDirectory)
                        ? Path.GetFullPath(scenario.WorkingDirectory)
                        : Path.GetFullPath(Path.Combine(scenarioFolder, scenario.WorkingDirectory))
            };
            if (scenario.IsolateLocalAppData)
            {
                isolatedLocalAppData = CreateIsolatedLocalAppData();
                startInfo.Environment["LOCALAPPDATA"] = isolatedLocalAppData;
                if (!string.IsNullOrWhiteSpace(scenario.IsolatedAppDataEnvironmentVariable))
                    startInfo.Environment[scenario.IsolatedAppDataEnvironmentVariable] = isolatedLocalAppData;
            }
            foreach (var argument in scenario.Arguments)
                startInfo.ArgumentList.Add(argument);

            process = Process.Start(startInfo) ?? throw new InvalidOperationException("Windows did not start the target process.");
            results.Add(ExecuteStep(process, new DesktopStep
            {
                Action = "waitForWindow",
                TitleContains = scenario.WindowTitle,
                TimeoutSeconds = scenario.StartupTimeoutSeconds
            }, 1));

            for (var index = 0; index < scenario.Steps.Count; index++)
            {
                var result = ExecuteStep(process, scenario.Steps[index], index + 2);
                results.Add(result);
                if (!result.Passed) break;
            }
        }
        catch (Exception exception)
        {
            results.Add(new StepResult("desktop", "run scenario", false, exception.ToString(), 0));
        }
        finally
        {
            if (scenario.CloseProcessWhenFinished && process is not null)
                CloseStartedProcess(process);
            process?.Dispose();
            if (isolatedLocalAppData is not null)
            {
                if (scenario.PreserveLocalAppDataOnFailure && results.Any(result => !result.Passed))
                {
                    results.Add(new StepResult("desktop", "preserve isolated app data", true, "App data and local diagnostic logs were preserved at " + isolatedLocalAppData, 0));
                    CopyIsolatedDiagnostics(isolatedLocalAppData, resultsPath, results);
                }
                else
                    DeleteIsolatedLocalAppData(isolatedLocalAppData);
            }
        }

        var report = new DesktopReport(startedAt, results);
        Directory.CreateDirectory(Path.GetDirectoryName(resultsPath)!);
        File.WriteAllText(resultsPath, JsonSerializer.Serialize(report, JsonOptions));
        foreach (var result in results)
            Console.WriteLine($"  {(result.Passed ? "PASS" : "FAIL")} desktop {result.Name}: {result.Detail}");
        return results.All(result => result.Passed) ? 0 : 1;
    }

    private static StepResult ExecuteStep(Process process, DesktopStep step, int index)
    {
        var started = Stopwatch.StartNew();
        var name = string.IsNullOrWhiteSpace(step.Name) ? step.Action : step.Name;
        try
        {
            var window = WaitForWindow(
                process,
                step.TimeoutSeconds > 0 ? step.TimeoutSeconds : 10,
                step.WindowTitleContains);
            switch (step.Action.Trim().ToLowerInvariant())
            {
                case "waitforwindow":
                    WaitForWindow(process, step.TimeoutSeconds > 0 ? step.TimeoutSeconds : 10, step.TitleContains);
                    break;
                case "assertprocessrunning":
                    if (process.HasExited)
                        throw new InvalidOperationException($"Target process exited with code {process.ExitCode}.");
                    break;
                case "assertwindow":
                    WaitForWindow(process, step.TimeoutSeconds > 0 ? step.TimeoutSeconds : 10, step.TitleContains);
                    break;
                case "waitforelement":
                    FindElement(window, step, wait: true);
                    break;
                case "click":
                    Click(window, FindElement(window, step, wait: true), doubleClick: false);
                    break;
                case "clickat":
                    ClickAt(window, step.X, step.Y);
                    break;
                case "doubleclick":
                    Click(window, FindElement(window, step, wait: true), doubleClick: true);
                    break;
                case "invoke":
                    Invoke(FindElement(window, step, wait: true));
                    break;
                case "presskey":
                    SendKey(window, step.Key ?? string.Empty);
                    break;
                case "setvalue":
                    SetValue(FindElement(window, step, wait: true), step.Value ?? string.Empty);
                    break;
                case "dragdrop":
                    if (string.IsNullOrWhiteSpace(step.SourceAutomationId) || string.IsNullOrWhiteSpace(step.TargetAutomationId))
                        throw new InvalidDataException("A dragDrop action requires sourceAutomationId and targetAutomationId.");
                    DragDrop(window,
                        FindElement(window, new DesktopStep { AutomationId = step.SourceAutomationId }, wait: true),
                        FindElement(window, new DesktopStep { AutomationId = step.TargetAutomationId }, wait: true));
                    break;
                case "asserttext":
                    FindElement(window, step, wait: true);
                    break;
                case "wait":
                    Thread.Sleep(Math.Clamp(step.Milliseconds, 0, 30000));
                    break;
                default:
                    throw new InvalidDataException($"Unsupported desktop action '{step.Action}'.");
            }

            if (!string.IsNullOrWhiteSpace(step.ExpectedWindowTitleContains))
                WaitForWindow(process, step.TimeoutSeconds > 0 ? step.TimeoutSeconds : 10, step.ExpectedWindowTitleContains);

            started.Stop();
            var detail = string.IsNullOrWhiteSpace(step.ExpectedWindowTitleContains)
                ? "Expected desktop state was observed."
                : $"Action completed and a visible window containing '{step.ExpectedWindowTitleContains}' appeared.";
            return new StepResult("desktop", $"{index}. {name}", true, detail, started.ElapsedMilliseconds);
        }
        catch (Exception exception)
        {
            started.Stop();
            return new StepResult("desktop", $"{index}. {name}", false, exception.ToString(), started.ElapsedMilliseconds);
        }
    }

    private static AutomationElement WaitForWindow(Process process, int timeoutSeconds, string? titleContains = null)
    {
        var until = DateTime.UtcNow.AddSeconds(Math.Clamp(timeoutSeconds, 1, 120));
        while (DateTime.UtcNow < until)
        {
            if (process.HasExited)
                throw new InvalidOperationException($"Target process exited with code {process.ExitCode} before the expected window appeared.");

            foreach (AutomationElement candidate in AutomationElement.RootElement.FindAll(TreeScope.Children, Condition.TrueCondition))
            {
                try
                {
                    if (candidate.Current.ProcessId != process.Id || candidate.Current.IsOffscreen)
                        continue;
                    var title = candidate.Current.Name ?? string.Empty;
                    if (string.IsNullOrEmpty(titleContains) || title.Contains(titleContains, StringComparison.OrdinalIgnoreCase))
                        return candidate;
                    // WPF can expose an owned modal as a descendant of its
                    // owner instead of an immediate child of the desktop.
                    var owned = candidate.FindAll(TreeScope.Descendants, new AndCondition(
                        new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Window),
                        new PropertyCondition(AutomationElement.ProcessIdProperty, process.Id)));
                    foreach (AutomationElement dialog in owned)
                    {
                        if (!dialog.Current.IsOffscreen &&
                            dialog.Current.Name.Contains(titleContains, StringComparison.OrdinalIgnoreCase))
                            return dialog;
                    }
                }
                catch (ElementNotAvailableException)
                {
                    // The window closed while UI Automation enumerated it. Retry until the timeout.
                }
            }
            Thread.Sleep(100);
        }

        var requested = string.IsNullOrEmpty(titleContains) ? "a visible target window" : $"a window containing '{titleContains}'";
        throw new TimeoutException($"Timed out waiting for {requested}. Process exited={process.HasExited}; visible and offscreen target windows: {DescribeWindows(process.Id)}");
    }

    private static string DescribeWindows(int processId)
    {
        var windows = new List<string>();
        foreach (AutomationElement candidate in AutomationElement.RootElement.FindAll(TreeScope.Children, Condition.TrueCondition))
        {
            try
            {
                var current = candidate.Current;
                if (current.ProcessId != processId) continue;
                var bounds = current.BoundingRectangle;
                windows.Add($"'{current.Name}' (offscreen={current.IsOffscreen}, bounds={bounds.Left:0},{bounds.Top:0},{bounds.Width:0}x{bounds.Height:0})");
            }
            catch (ElementNotAvailableException)
            {
                windows.Add("<window closed during inspection>");
            }
        }
        return windows.Count == 0 ? "<none found>" : string.Join("; ", windows);
    }

    private static AutomationElement FindElement(AutomationElement window, DesktopStep step, bool wait)
    {
        var until = DateTime.UtcNow.AddSeconds(wait ? Math.Clamp(step.TimeoutSeconds > 0 ? step.TimeoutSeconds : 10, 1, 120) : 0);
        do
        {
            foreach (AutomationElement element in window.FindAll(TreeScope.Descendants, Condition.TrueCondition))
            {
                try
                {
                    var current = element.Current;
                    if (!string.IsNullOrEmpty(step.AutomationId)
                        && !string.Equals(current.AutomationId, step.AutomationId, StringComparison.OrdinalIgnoreCase))
                        continue;
                    if (!string.IsNullOrEmpty(step.ControlType)
                        && !string.Equals(current.ControlType.ProgrammaticName.Replace("ControlType.", "", StringComparison.OrdinalIgnoreCase), step.ControlType, StringComparison.OrdinalIgnoreCase))
                        continue;
                    if (!string.IsNullOrEmpty(step.Name)
                        && !string.Equals(current.Name, step.Name, StringComparison.OrdinalIgnoreCase)
                        && !(step.ContainsName && current.Name.Contains(step.Name, StringComparison.OrdinalIgnoreCase)))
                        continue;
                    if (!string.IsNullOrEmpty(step.TextContains)
                        && !current.Name.Contains(step.TextContains, StringComparison.OrdinalIgnoreCase))
                        continue;
                    return element;
                }
                catch (ElementNotAvailableException)
                {
                    // Ignore stale UI Automation elements and retry.
                }
            }

            if (DateTime.UtcNow >= until) break;
            Thread.Sleep(100);
        } while (true);

        throw new InvalidOperationException($"Could not find the requested UI element. Name='{step.Name}', AutomationId='{step.AutomationId}', ControlType='{step.ControlType}', TextContains='{step.TextContains}'.");
    }

    private static void Invoke(AutomationElement element)
    {
        if (!element.TryGetCurrentPattern(InvokePattern.Pattern, out var pattern))
            throw new InvalidOperationException($"'{element.Current.Name}' does not expose UI Automation's Invoke pattern.");
        ((InvokePattern)pattern).Invoke();
    }

    private static void SendKey(AutomationElement window, string keySequence)
    {
        var windowHandle = new IntPtr(window.Current.NativeWindowHandle);
        if (windowHandle == IntPtr.Zero)
            throw new InvalidOperationException($"'{window.Current.Name}' does not have a native window handle for keyboard input.");

        var parts = keySequence.Split('+', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        if (parts.Length == 0) throw new InvalidDataException("A pressKey action requires a key value, such as 'Alt+S'.");

        var modifiers = parts.Take(parts.Length - 1).Select(ToVirtualKey).ToArray();
        var key = ToVirtualKey(parts[^1]);
        SetForegroundWindow(windowHandle);
        Thread.Sleep(100);

        foreach (var modifier in modifiers) keybd_event(modifier, 0, 0, UIntPtr.Zero);
        keybd_event(key, 0, 0, UIntPtr.Zero);
        keybd_event(key, 0, 0x0002, UIntPtr.Zero);
        foreach (var modifier in modifiers.Reverse()) keybd_event(modifier, 0, 0x0002, UIntPtr.Zero);
        Thread.Sleep(150);
    }

    private static byte ToVirtualKey(string key) => key.ToUpperInvariant() switch
    {
        "ALT" => 0x12,
        "CTRL" or "CONTROL" => 0x11,
        "SHIFT" => 0x10,
        "ENTER" or "RETURN" => 0x0D,
        "ESC" or "ESCAPE" => 0x1B,
        "TAB" => 0x09,
        "SPACE" => 0x20,
        "UP" => 0x26,
        "DOWN" => 0x28,
        "LEFT" => 0x25,
        "RIGHT" => 0x27,
        _ when key.Length == 1 && char.IsLetterOrDigit(key[0]) => (byte)char.ToUpperInvariant(key[0]),
        _ when key.Length >= 2 && key[0] is 'F' or 'f' && int.TryParse(key.AsSpan(1), out var functionKey) && functionKey is >= 1 and <= 12 => (byte)(0x70 + functionKey - 1),
        _ => throw new InvalidDataException($"Unsupported desktop keyboard key '{key}'.")
    };

    private static void SetValue(AutomationElement element, string value)
    {
        if (!element.TryGetCurrentPattern(ValuePattern.Pattern, out var pattern))
            throw new InvalidOperationException($"'{element.Current.Name}' does not expose UI Automation's Value pattern.");
        ((ValuePattern)pattern).SetValue(value);
    }

    private static void Click(AutomationElement window, AutomationElement element, bool doubleClick)
    {
        var windowHandle = new IntPtr(window.Current.NativeWindowHandle);
        if (windowHandle != IntPtr.Zero && !SetWindowPos(windowHandle, IntPtr.Zero, 50, 50, 0, 0, 0x0001 | 0x0004 | 0x0040))
        {
            var error = Marshal.GetLastWin32Error();
            throw new InvalidOperationException($"TestThisPuppy could not move the target window onto the primary screen. Win32 error {error}: {new System.ComponentModel.Win32Exception(error).Message}.");
        }
        SetForegroundWindow(windowHandle);
        Thread.Sleep(100);

        var clickableElement = element;
        var bounds = clickableElement.Current.BoundingRectangle;
        for (var depth = 0; (bounds.IsEmpty || bounds.Width < 2 || bounds.Height < 2) && depth < 8; depth++)
        {
            var parent = TreeWalker.ControlViewWalker.GetParent(clickableElement);
            if (parent is null) break;
            clickableElement = parent;
            bounds = clickableElement.Current.BoundingRectangle;
        }
        if (bounds.IsEmpty || bounds.Width < 2 || bounds.Height < 2)
            throw new InvalidOperationException($"'{element.Current.Name}' has no clickable on-screen bounds. Matched UIA control: {element.Current.ControlType.ProgrammaticName}, offscreen={element.Current.IsOffscreen}, nativeHandle={element.Current.NativeWindowHandle}.");

        var x = (int)(bounds.Left + bounds.Width / 2);
        var y = (int)(bounds.Top + bounds.Height / 2);
        var point = new NativePoint { X = x, Y = y };
        if (!ScreenToClient(windowHandle, ref point))
        {
            var error = Marshal.GetLastWin32Error();
            throw new InvalidOperationException($"Windows could not map the UI Automation target into client coordinates. Win32 error {error}: {new System.ComponentModel.Win32Exception(error).Message}.");
        }
        var coordinates = new IntPtr(unchecked((point.Y << 16) | (point.X & 0xffff)));
        PostMouseMessage(windowHandle, 0x0200, IntPtr.Zero, coordinates, "move");
        PostMouseMessage(windowHandle, 0x0201, new IntPtr(0x0001), coordinates, "mouse down");
        PostMouseMessage(windowHandle, 0x0202, IntPtr.Zero, coordinates, "mouse up");
        if (doubleClick)
        {
            Thread.Sleep(100);
            PostMouseMessage(windowHandle, 0x0203, new IntPtr(0x0001), coordinates, "double click");
            PostMouseMessage(windowHandle, 0x0202, IntPtr.Zero, coordinates, "double-click release");
        }
    }

    private static void ClickAt(AutomationElement window, double? x, double? y)
    {
        if (x is not (> 0 and < 1) || y is not (> 0 and < 1))
            throw new InvalidDataException("A clickAt action requires fractional x and y inside the target window.");

        var bounds = window.Current.BoundingRectangle;
        if (bounds.IsEmpty || bounds.Width < 2 || bounds.Height < 2)
            throw new InvalidOperationException("The target window has no visible bounds.");

        var screen = new NativePoint
        {
            X = (int)(bounds.Left + bounds.Width * x.Value),
            Y = (int)(bounds.Top + bounds.Height * y.Value)
        };
        var target = new IntPtr(window.Current.NativeWindowHandle);
        if (target == IntPtr.Zero)
            throw new InvalidOperationException("The target window has no native handle.");
        const uint keepPositionAndSize = 0x0001 | 0x0002;
        var alreadyTopmost = (GetWindowLong(target, -20) & 0x00000008) != 0;
        if (!alreadyTopmost && !SetWindowPos(target, new IntPtr(-1), 0, 0, 0, 0, keepPositionAndSize))
            throw new InvalidOperationException("Windows could not raise the target for the click.");
        try
        {
            SetForegroundWindow(target);
            if (!SetCursorPos(screen.X, screen.Y))
                throw new InvalidOperationException("Windows could not position the mouse inside the target window.");
            Thread.Sleep(120);
            if (GetAncestor(WindowFromPoint(screen), 2) != target)
                throw new InvalidOperationException("The target window is covered at the requested click location.");
            mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero);
            mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero);
            Thread.Sleep(120);
        }
        finally
        {
            if (!alreadyTopmost)
                SetWindowPos(target, new IntPtr(-2), 0, 0, 0, 0, keepPositionAndSize);
        }
    }

    private static void DragDrop(AutomationElement window, AutomationElement source, AutomationElement target)
    {
        var windowHandle = new IntPtr(window.Current.NativeWindowHandle);
        if (windowHandle == IntPtr.Zero)
            throw new InvalidOperationException($"'{window.Current.Name}' does not have a native window handle for drag-and-drop input.");
        if (!SetWindowPos(windowHandle, IntPtr.Zero, 50, 50, 0, 0, 0x0001 | 0x0004 | 0x0040))
        {
            var error = Marshal.GetLastWin32Error();
            throw new InvalidOperationException($"TestThisPuppy could not move the target window onto the primary screen. Win32 error {error}: {new System.ComponentModel.Win32Exception(error).Message}.");
        }
        SetForegroundWindow(windowHandle);
        Thread.Sleep(150);

        var start = CenterOf(source, "drag source");
        var end = CenterOf(target, "drop target");
        if (!SetCursorPos(start.X, start.Y))
            throw new InvalidOperationException("Windows could not position the mouse at the drag source.");
        Thread.Sleep(150);
        mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero);
        try
        {
            Thread.Sleep(120);
            const int movementSteps = 12;
            for (var step = 1; step <= movementSteps; step++)
            {
                var x = start.X + (end.X - start.X) * step / movementSteps;
                var y = start.Y + (end.Y - start.Y) * step / movementSteps;
                if (!SetCursorPos(x, y))
                    throw new InvalidOperationException("Windows could not move the mouse while dragging.");
                Thread.Sleep(35);
            }
            Thread.Sleep(200);
        }
        finally
        {
            mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero);
        }
        Thread.Sleep(250);
    }

    private static NativePoint CenterOf(AutomationElement element, string role)
    {
        var bounds = element.Current.BoundingRectangle;
        if (bounds.IsEmpty || bounds.Width < 2 || bounds.Height < 2 || element.Current.IsOffscreen)
            throw new InvalidOperationException($"The {role} '{element.Current.Name}' has no visible on-screen bounds.");
        return new NativePoint { X = (int)(bounds.Left + bounds.Width / 2), Y = (int)(bounds.Top + bounds.Height / 2) };
    }

    private static void PostMouseMessage(IntPtr windowHandle, uint message, IntPtr buttonState, IntPtr coordinates, string action)
    {
        if (!PostMessage(windowHandle, message, buttonState, coordinates))
        {
            var error = Marshal.GetLastWin32Error();
            throw new InvalidOperationException($"Windows could not post the {action} message to the target window. Win32 error {error}: {new System.ComponentModel.Win32Exception(error).Message}.");
        }
    }

    private static string CreateIsolatedLocalAppData()
    {
        var temporaryRoot = Path.GetFullPath(Path.Combine(Path.GetTempPath(), "TestThisPuppy", "DesktopRuns"));
        var isolatedFolder = Path.GetFullPath(Path.Combine(temporaryRoot, Guid.NewGuid().ToString("N")));
        if (!isolatedFolder.StartsWith(temporaryRoot + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("The isolated desktop data folder resolved outside the TestThisPuppy temporary root.");
        Directory.CreateDirectory(isolatedFolder);
        return isolatedFolder;
    }

    private static void DeleteIsolatedLocalAppData(string isolatedFolder)
    {
        try
        {
            var temporaryRoot = Path.GetFullPath(Path.Combine(Path.GetTempPath(), "TestThisPuppy", "DesktopRuns"));
            var resolvedFolder = Path.GetFullPath(isolatedFolder);
            if (!resolvedFolder.StartsWith(temporaryRoot + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException("Refusing to remove an isolated desktop data folder outside the TestThisPuppy temporary root.");
            if (Directory.Exists(resolvedFolder))
                Directory.Delete(resolvedFolder, recursive: true);
        }
        catch (Exception exception)
        {
            Console.Error.WriteLine("Could not clean the isolated desktop data folder: " + exception);
        }
    }

    private static void CopyIsolatedDiagnostics(string isolatedFolder, string resultsPath, List<StepResult> results)
    {
        try
        {
            var source = Path.Combine(isolatedFolder, "Logs");
            if (!Directory.Exists(source)) return;
            var destination = Path.Combine(Path.GetDirectoryName(resultsPath)!, "diagnostics");
            Directory.CreateDirectory(destination);
            foreach (var file in Directory.GetFiles(source, "ukams-errors-*.jsonl"))
                File.Copy(file, Path.Combine(destination, Path.GetFileName(file)), overwrite: true);
            results.Add(new StepResult("desktop", "copy isolated diagnostics", true, "Local app error logs were copied to " + destination, 0));
        }
        catch (Exception exception)
        {
            results.Add(new StepResult("desktop", "copy isolated diagnostics", false, exception.ToString(), 0));
        }
    }

    private static void CloseStartedProcess(Process process)
    {
        try
        {
            if (process.HasExited) return;
            process.CloseMainWindow();
            if (!process.WaitForExit(5000))
            {
                // Only the process launched by this scenario is stopped here.
                process.Kill(entireProcessTree: true);
                process.WaitForExit(5000);
            }
        }
        catch (Exception exception)
        {
            Console.Error.WriteLine("Could not close the scenario process cleanly: " + exception);
        }
    }

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr windowHandle);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool SetWindowPos(IntPtr windowHandle, IntPtr insertAfter, int x, int y, int width, int height, uint flags);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool ScreenToClient(IntPtr windowHandle, ref NativePoint point);

    [DllImport("user32.dll")]
    private static extern IntPtr WindowFromPoint(NativePoint point);

    [DllImport("user32.dll")]
    private static extern IntPtr GetAncestor(IntPtr window, uint flags);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongW")]
    private static extern int GetWindowLong(IntPtr window, int index);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool SetCursorPos(int x, int y);

    [DllImport("user32.dll")]
    private static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extraInfo);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool PostMessage(IntPtr windowHandle, uint message, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern void keybd_event(byte virtualKey, byte scanCode, uint flags, UIntPtr extraInfo);

    [StructLayout(LayoutKind.Sequential)]
    private struct NativePoint
    {
        public int X;
        public int Y;
    }

    private sealed class DesktopScenario
    {
        public string Executable { get; set; } = string.Empty;
        public string? WorkingDirectory { get; set; }
        public string? WindowTitle { get; set; }
        public int StartupTimeoutSeconds { get; set; } = 30;
        public bool CloseProcessWhenFinished { get; set; } = true;
        public bool IsolateLocalAppData { get; set; } = true;
        public bool PreserveLocalAppDataOnFailure { get; set; }
        public string? IsolatedAppDataEnvironmentVariable { get; set; }
        public List<string> Arguments { get; set; } = [];
        public List<DesktopStep> Steps { get; set; } = [];
    }

    private sealed class DesktopStep
    {
        public string Action { get; set; } = string.Empty;
        public string? Name { get; set; }
        public string? AutomationId { get; set; }
        public string? ControlType { get; set; }
        public string? TitleContains { get; set; }
        public string? WindowTitleContains { get; set; }
        public string? ExpectedWindowTitleContains { get; set; }
        public string? TextContains { get; set; }
        public bool ContainsName { get; set; }
        public string? Value { get; set; }
        public string? Key { get; set; }
        public double? X { get; set; }
        public double? Y { get; set; }
        public string? SourceAutomationId { get; set; }
        public string? TargetAutomationId { get; set; }
        public int TimeoutSeconds { get; set; } = 10;
        public int Milliseconds { get; set; }
    }

    private sealed record StepResult(string Kind, string Name, bool Passed, string Detail, long Millis);
    private sealed record DesktopReport(DateTimeOffset StartedAtUtc, IReadOnlyList<StepResult> Results);
}
