using System;
using System.Diagnostics;
using System.IO;
using System.Linq;

static class StandInProgram
{
    static int Main(string[] args)
    {
        string[] command = File.ReadAllLines(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "stand-in.txt"));
        string line = string.Join(" ", command.Skip(1).Concat(args).Select(Quoted));
        ProcessStartInfo start = new ProcessStartInfo(command[0], line);
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        using (Process launcher = Process.Start(start))
        {
            launcher.WaitForExit();
            return launcher.ExitCode;
        }
    }

    static string Quoted(string argument)
    {
        int ending = argument.Length - argument.TrimEnd('\\').Length;
        return "\"" + argument + new string('\\', ending) + "\"";
    }
}
