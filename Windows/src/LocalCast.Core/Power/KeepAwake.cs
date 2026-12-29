using System.Runtime.InteropServices;

namespace LocalCast.Core.Power;

public sealed class KeepAwake : IDisposable
{
    private const uint PowerRequestContextVersion = 0;
    private const uint PowerRequestContextSimpleString = 0x1;
    private static readonly IntPtr InvalidHandle = new(-1);

    private enum PowerRequestType
    {
        DisplayRequired = 0,
        SystemRequired = 1,
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct ReasonContext
    {
        public uint Version;
        public uint Flags;
        [MarshalAs(UnmanagedType.LPWStr)]
        public string SimpleReasonString;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr PowerCreateRequest(ref ReasonContext context);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool PowerSetRequest(IntPtr handle, PowerRequestType type);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool PowerClearRequest(IntPtr handle, PowerRequestType type);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr handle);

    private IntPtr _handle;

    private KeepAwake(IntPtr handle) => _handle = handle;

    public static KeepAwake? Acquire(string reason)
    {
        if (!OperatingSystem.IsWindows()) return null;
        try
        {
            var context = new ReasonContext
            {
                Version = PowerRequestContextVersion,
                Flags = PowerRequestContextSimpleString,
                SimpleReasonString = reason,
            };
            var handle = PowerCreateRequest(ref context);
            if (handle == IntPtr.Zero || handle == InvalidHandle) return null;

            PowerSetRequest(handle, PowerRequestType.DisplayRequired);
            PowerSetRequest(handle, PowerRequestType.SystemRequired);
            return new KeepAwake(handle);
        }
        catch
        {
            return null;
        }
    }

    public void Dispose()
    {
        var handle = Interlocked.Exchange(ref _handle, IntPtr.Zero);
        if (handle == IntPtr.Zero) return;
        try
        {
            PowerClearRequest(handle, PowerRequestType.DisplayRequired);
            PowerClearRequest(handle, PowerRequestType.SystemRequired);
        }
        finally
        {
            CloseHandle(handle);
        }
    }
}
