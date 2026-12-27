using System.Diagnostics;
using System.IO;

static class StandIn
{
    static int Main(string[] args)
    {
        string[] java = File.ReadAllLines("stand-in/java");
        ProcessStartInfo start = new ProcessStartInfo(java[0], java[1] + " \"" + string.Join("\" \"", args) + "\"");
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        using (Process game = Process.Start(start))
        {
            game.WaitForExit();
            return game.ExitCode;
        }
    }
}
