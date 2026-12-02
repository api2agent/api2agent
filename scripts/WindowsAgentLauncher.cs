using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text;
using System.Windows.Forms;

internal static class WindowsAgentLauncher
{
    private const int FooterSize = 16;
    private const int MaximumJarSize = 128 * 1024 * 1024;
    private const int MaximumReviewSize = 2 * 1024 * 1024;

    [STAThread]
    private static void Main()
    {
        string work = null;
        try
        {
            using (var executable = File.OpenRead(Assembly.GetExecutingAssembly().Location))
            using (var footer = new BinaryReader(executable, Encoding.ASCII))
            {
                executable.Seek(-FooterSize, SeekOrigin.End);
                int jarSize = footer.ReadInt32();
                int reviewSize = footer.ReadInt32();
                string marker = Encoding.ASCII.GetString(footer.ReadBytes(8));
                long payload = executable.Length - FooterSize - jarSize - reviewSize;
                if (marker != "API2AG01" || jarSize < 1 || jarSize > MaximumJarSize ||
                    reviewSize < 1 || reviewSize > MaximumReviewSize || payload < 1)
                {
                    throw new InvalidDataException();
                }

                work = CreateWorkspace();
                executable.Position = payload;
                CopyPayload(executable, Path.Combine(work, "api2agent.jar"), jarSize);
                CopyPayload(executable, Path.Combine(work, "review.json"), reviewSize);
            }

            var runtime = Path.Combine(work, "runtime");
            using (var resource = Assembly.GetExecutingAssembly().GetManifestResourceStream("api2agent-runtime.zip"))
            using (var archive = new ZipArchive(resource, ZipArchiveMode.Read))
            {
                archive.ExtractToDirectory(runtime);
            }

            var launch = new ProcessStartInfo(Path.Combine(runtime, "bin", "javaw.exe"),
                "-jar api2agent.jar local --review review.json --ui")
            {
                WorkingDirectory = work,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            foreach (var variable in new[] { "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH" })
            {
                launch.EnvironmentVariables.Remove(variable);
            }
            using (var agent = Process.Start(launch))
            {
                agent.WaitForExit();
                if (agent.ExitCode != 0)
                {
                    throw new InvalidOperationException();
                }
            }
        }
        catch (Exception)
        {
            MessageBox.Show("The local agent could not start. Download a fresh copy from Studio and try again.",
                "API2Agent", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            if (work != null)
            {
                try { Directory.Delete(work, true); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
        }
    }

    private static string CreateWorkspace()
    {
        var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "api2agent", "agent-sessions");
        var directory = Path.Combine(root, Guid.NewGuid().ToString("N"));
        var access = new DirectorySecurity();
        access.SetAccessRuleProtection(true, false);
        using (var identity = WindowsIdentity.GetCurrent())
        {
            access.AddAccessRule(new FileSystemAccessRule(identity.User, FileSystemRights.FullControl,
                InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit, PropagationFlags.None,
                AccessControlType.Allow));
        }
        Directory.CreateDirectory(directory, access);
        return directory;
    }

    private static void CopyPayload(Stream source, string destination, int length)
    {
        var buffer = new byte[65536];
        using (var output = new FileStream(destination, FileMode.CreateNew, FileAccess.Write))
        {
            while (length > 0)
            {
                int count = source.Read(buffer, 0, Math.Min(buffer.Length, length));
                if (count == 0) throw new EndOfStreamException();
                output.Write(buffer, 0, count);
                length -= count;
            }
        }
    }
}
