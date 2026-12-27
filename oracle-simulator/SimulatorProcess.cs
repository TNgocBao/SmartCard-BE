using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

// Each managed simulator owns a hidden console. Signals never target the user's terminal.
public static class SimulatorProcess
{
    private const uint GenericRead = 0x80000000;
    private const uint ShareReadWrite = 0x00000003;
    private const uint OpenExisting = 3;
    private const uint NormalAttributes = 0x00000080;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct StartupInfo
    {
        public int size;
        public string reserved, desktop, title;
        public int x, y, width, height, xChars, yChars, fill, flags;
        public short show, reservedSize;
        public IntPtr reservedBytes, input, output, error;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ProcessInfo { public IntPtr process, thread; public int pid, tid; }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CreateProcess(string app, System.Text.StringBuilder args,
        IntPtr processSecurity, IntPtr threadSecurity, bool inherit, uint flags,
        IntPtr environment, string directory, ref StartupInfo startup, out ProcessInfo process);
    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetHandleInformation(IntPtr handle, uint mask, uint flags);
    [DllImport("kernel32.dll", EntryPoint = "CreateFileW", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
    private static extern SafeFileHandle CreateFile(string name, uint access, uint sharing,
        IntPtr security, uint disposition, uint attributes, IntPtr template);
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32.dll")] private static extern bool FreeConsole();
    [DllImport("kernel32.dll", SetLastError = true)] private static extern bool AttachConsole(uint pid);
    [DllImport("kernel32.dll")] private static extern bool SetConsoleCtrlHandler(IntPtr handler, bool add);
    [DllImport("kernel32.dll", SetLastError = true)] private static extern bool GenerateConsoleCtrlEvent(uint signal, uint group);

    private static SafeFileHandle OpenNullInput()
    {
        // NUL is a Windows character device, not a regular file. Windows PowerShell
        // uses .NET Framework, whose FileStream(string, ...) rejects device paths.
        var input = CreateFile("NUL", GenericRead, ShareReadWrite, IntPtr.Zero,
            OpenExisting, NormalAttributes, IntPtr.Zero);
        if (input.IsInvalid)
        {
            int error = Marshal.GetLastWin32Error();
            input.Dispose();
            throw new Win32Exception(error);
        }
        return input;
    }

    public static int Start(string executable, string arguments, string directory, string log)
    {
        using (var output = new FileStream(log, FileMode.CreateNew, FileAccess.Write, FileShare.ReadWrite))
        using (var input = OpenNullInput())
        {
            var stdout = output.SafeFileHandle.DangerousGetHandle();
            var stdin = input.DangerousGetHandle();
            if (!SetHandleInformation(stdout, 1, 1) || !SetHandleInformation(stdin, 1, 1))
                throw new Win32Exception();
            var startup = new StartupInfo {
                size = Marshal.SizeOf(typeof(StartupInfo)), flags = 0x101, show = 0,
                input = stdin, output = stdout, error = stdout
            };
            ProcessInfo process;
            var command = new System.Text.StringBuilder("\"" + executable + "\" " + arguments);
            if (!CreateProcess(executable, command, IntPtr.Zero, IntPtr.Zero, true,
                    0x10, IntPtr.Zero, directory, ref startup, out process))
                throw new Win32Exception();
            CloseHandle(process.thread);
            CloseHandle(process.process);
            return process.pid;
        }
    }

    public static void Stop(int pid, string executable, long startedAt)
    {
        using (var process = Process.GetProcessById(pid))
        {
            if (!String.Equals(process.MainModule.FileName, executable, StringComparison.OrdinalIgnoreCase)
                    || process.StartTime.ToUniversalTime().Ticks != startedAt)
                throw new InvalidOperationException("Simulator process identity changed; stopped.");
            FreeConsole();
            if (!AttachConsole((uint)pid)) throw new Win32Exception();
            try {
                SetConsoleCtrlHandler(IntPtr.Zero, true);
                if (!GenerateConsoleCtrlEvent(0, 0)) throw new Win32Exception();
                if (!process.WaitForExit(30000))
                    throw new TimeoutException("Simulator did not save and stop. It has not been force-killed.");
            } finally { FreeConsole(); }
        }
    }
}
