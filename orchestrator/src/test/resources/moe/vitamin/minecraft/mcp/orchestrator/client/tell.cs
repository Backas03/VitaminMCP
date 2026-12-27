using System;
using System.IO;

static class Tell
{
    static int Main()
    {
        File.WriteAllLines("given", Environment.GetCommandLineArgs());
        return 42;
    }
}
