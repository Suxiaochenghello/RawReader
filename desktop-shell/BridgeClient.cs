using System.Diagnostics;
using System.Text;

namespace RawReader.Desktop;

internal sealed class BridgeException : Exception
{
    public BridgeException(string message) : base(message) { }
}

internal sealed record BridgeResponse(int Status, string Mime, byte[] Body);

internal sealed record StationInfo(
    string Id, string Name, string Dir, int Port, string Access, string AllowClients,
    string ServerPub, bool Running, string Url)
{
    public bool KeyAccess => Access == "key";
    public override string ToString() => $"{Name}  ·  {Port}" + (Running ? "  [运行中]" : "");
}

internal sealed record CredentialInfo(
    string Id, string Name, string Url, string ClientKey, string ServerPub, string ClientPub)
{
    public override string ToString() =>
        (string.IsNullOrEmpty(Name) ? "未命名" : Name) + (string.IsNullOrEmpty(Url) ? "" : "  ·  " + Url);
}

/// <summary>Drives the Java RRP bridge process over stdin/stdout (line protocol, Base64 fields).</summary>
internal sealed class BridgeClient : IDisposable
{
    private readonly Process process;
    private readonly StreamWriter input;
    private readonly StreamReader output;
    private readonly object sync = new();

    public BridgeClient(string classPath, string javaExe)
    {
        process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = javaExe,
                UseShellExecute = false,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true,
                StandardOutputEncoding = new UTF8Encoding(false),
                StandardErrorEncoding = Encoding.UTF8
            }
        };
        process.StartInfo.ArgumentList.Add("-Dfile.encoding=UTF-8");
        process.StartInfo.ArgumentList.Add("-cp");
        process.StartInfo.ArgumentList.Add(classPath);
        process.StartInfo.ArgumentList.Add("com.rawreader.desktop.BridgeMain");
        process.Start();
        process.ErrorDataReceived += (_, e) => { if (!string.IsNullOrEmpty(e.Data)) Debug.WriteLine(e.Data); };
        process.BeginErrorReadLine();
        input = process.StandardInput;
        input.AutoFlush = false;
        output = process.StandardOutput;
    }

    // ---------------- low-level protocol ----------------

    private static string B64(string value) => Convert.ToBase64String(Encoding.UTF8.GetBytes(value));

    private static string UnB64(string value) => Encoding.UTF8.GetString(Convert.FromBase64String(value));

    private void WriteCommand(string cmd, params string[] args)
    {
        input.Write(cmd);
        foreach (var arg in args)
        {
            input.Write('\t');
            input.Write(B64(arg ?? ""));
        }
        input.Write('\n');
        input.Flush();
    }

    private string ReadLineChecked() => output.ReadLine() ?? throw new IOException("Java bridge exited");

    private static void CheckOk(string[] fields)
    {
        if (fields[0] == "ERR")
            throw new BridgeException(fields.Length > 1 ? UnB64(fields[1]) : "Java bridge error");
        if (fields[0] != "OK")
            throw new IOException("Invalid Java bridge response: " + fields[0]);
    }

    private string[] Exchange(string cmd, Action<long, long>? progress, params string[] args)
    {
        lock (sync)
        {
            WriteCommand(cmd, args);
            while (true)
            {
                var line = ReadLineChecked();
                if (line.StartsWith("PROGRESS\t", StringComparison.Ordinal))
                {
                    var p = line.Split('\t');
                    if (p.Length >= 3 && long.TryParse(p[1], out var done) && long.TryParse(p[2], out var total))
                        progress?.Invoke(done, total);
                    continue;
                }
                return line.Split('\t');
            }
        }
    }

    private void Command(string cmd, params string[] args)
    {
        var f = Exchange(cmd, null, args);
        CheckOk(f);
    }

    private string CommandValue(string cmd, params string[] args)
    {
        var f = Exchange(cmd, null, args);
        CheckOk(f);
        return f.Length > 1 ? UnB64(f[1]) : "";
    }

    private List<string[]> Rows(string cmd, params string[] args)
    {
        lock (sync)
        {
            WriteCommand(cmd, args);
            var head = ReadLineChecked().Split('\t');
            CheckOk(head);
            var count = head.Length > 1 ? int.Parse(head[1]) : 0;
            var rows = new List<string[]>(count);
            for (var i = 0; i < count; i++)
            {
                var parts = ReadLineChecked().Split('\t');
                var decoded = new string[parts.Length];
                for (var j = 0; j < parts.Length; j++) decoded[j] = UnB64(parts[j]);
                rows.Add(decoded);
            }
            return rows;
        }
    }

    // ---------------- RRP requests & transfers ----------------

    public BridgeResponse Get(string url)
    {
        lock (sync)
        {
            WriteCommand("GET", url);
            var line = ReadLineChecked();
            var f = line.Split('\t');
            if (f[0] == "ERR") throw new BridgeException(f.Length > 1 ? UnB64(f[1]) : "Java bridge error");
            if (f.Length != 3 || !int.TryParse(f[0], out var status))
                throw new IOException("Invalid Java bridge response");
            return new BridgeResponse(status, UnB64(f[1]), Convert.FromBase64String(f[2]));
        }
    }

    public void Upload(string baseUrl, string localPath, string remotePath, Action<long, long>? progress = null)
    {
        var f = Exchange("UPLOAD", progress, baseUrl, localPath, remotePath);
        CheckOk(f);
    }

    public void Download(string baseUrl, string remotePath, string localPath, Action<long, long>? progress = null)
    {
        var f = Exchange("DOWNLOAD", progress, baseUrl, remotePath, localPath);
        CheckOk(f);
    }

    // ---------------- stations ----------------

    public string DataDir() => CommandValue("DATA_DIR");

    public void ValidateSite(string dir) => Command("STATION_VALIDATE", dir);

    public List<StationInfo> Stations() => Rows("STATIONS")
        .Select(r => new StationInfo(
            r[0], r[1], r[2], int.Parse(r[3]), r[4], r[5], r[6], r[7] == "1", r[8]))
        .ToList();

    public string QuickStation(string name, int port, string access) =>
        CommandValue("STATION_QUICK", name, port.ToString(), access);

    public string AddStation(string name, string dir, int port, string access) =>
        CommandValue("STATION_ADD", name, dir, port.ToString(), access);

    public bool SaveStation(string id, string name, int port, string access, string allowClients) =>
        CommandValue("STATION_SAVE", id, name, port.ToString(), access, allowClients) == "1";

    public void StartStation(string id) => Command("STATION_START", id);

    public void StopStation(string id) => Command("STATION_STOP", id);

    public void DeleteStation(string id) => Command("STATION_DELETE", id);

    public string StationPub(string id) => CommandValue("STATION_PUB", id);

    // ---------------- credentials ----------------

    public List<CredentialInfo> Credentials() => Rows("CREDS")
        .Select(r => new CredentialInfo(r[0], r[1], r[2], r[3], r[4], r[5]))
        .ToList();

    public string SaveCredential(string id, string name, string url, string clientKey, string serverPub) =>
        CommandValue("CRED_SAVE", id, name, url, clientKey, serverPub);

    public void DeleteCredential(string id) => Command("CRED_DELETE", id);

    public (string PrivateKey, string PublicKey) GenerateKey()
    {
        var f = Exchange("CRED_GENKEY", null);
        CheckOk(f);
        if (f.Length < 3) throw new IOException("Invalid CRED_GENKEY response");
        return (UnB64(f[1]), UnB64(f[2]));
    }

    public void Dispose()
    {
        try { input.Close(); } catch { }
        try { output.Close(); } catch { }
        try { if (!process.HasExited) process.Kill(true); } catch { }
        process.Dispose();
    }
}
