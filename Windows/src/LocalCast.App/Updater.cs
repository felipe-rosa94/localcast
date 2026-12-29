using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Text.Json;

namespace LocalCast.App;

public record AppUpdate(Version Version, string InstallerUrl);

public static class Updater
{
    private const string LatestReleaseUrl = "https://api.github.com/repos/felipe-rosa94/localcast/releases/latest";
    private const string InstallerName = "LocalCast-Setup.exe";

    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("LocalCast");
        return client;
    }

    public static async Task<AppUpdate?> CheckAsync()
    {
        using var doc = JsonDocument.Parse(await Http.GetStringAsync(LatestReleaseUrl));
        var release = doc.RootElement;

        var current = typeof(Updater).Assembly.GetName().Version;
        if (!Version.TryParse(release.GetProperty("tag_name").GetString()?.TrimStart('v'), out var latest) || latest <= current)
            return null;

        foreach (var asset in release.GetProperty("assets").EnumerateArray())
        {
            if (asset.GetProperty("name").GetString() == InstallerName)
                return new AppUpdate(latest, asset.GetProperty("browser_download_url").GetString()!);
        }
        return null;
    }

    public static async Task DownloadAndRunAsync(AppUpdate update)
    {
        var path = Path.Combine(Directory.CreateTempSubdirectory("LocalCast-").FullName, InstallerName);
        await using (var file = File.Create(path))
        await using (var stream = await Http.GetStreamAsync(update.InstallerUrl))
        {
            await stream.CopyToAsync(file);
        }
        Process.Start(new ProcessStartInfo(path) { UseShellExecute = true });
    }
}
