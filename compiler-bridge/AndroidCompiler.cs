using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Nopen.Compiler.Emission;

namespace Nopen.Compiler;

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase, PropertyNameCaseInsensitive = true)]
[JsonSerializable(typeof(ProjectManifest))]
internal partial class AndroidManifestJson : JsonSerializerContext;

internal static partial class ProjectCli
{
    private static readonly object BuildLock = new();
    private sealed record SdkBindings(string[] Manifests, ImportSelection[] Imports, HostRefSelection[] HostRefs);

    private static SdkBindings ReadAndroidSdk(string projectDir)
    {
        var sdk = Path.Combine(projectDir, "nopen-sdk");
        var catalog = Path.Combine(sdk, "api2.editor.json");
        if (!File.Exists(catalog))
            return new([], [], []);
        using var document = JsonDocument.Parse(File.ReadAllBytes(catalog));
        var manifests = new List<string>();
        var imports = new List<ImportSelection>();
        foreach (var provider in document.RootElement.GetProperty("providers").EnumerateObject())
        {
            if (!provider.Name.StartsWith("os.", StringComparison.Ordinal) ||
                provider.Name.Length == 3 || provider.Name.Skip(3).Any(c => c is < 'a' or > 'z'))
                throw new FormatException("Invalid SDK provider: " + provider.Name);
            var manifest = Path.Combine(sdk, provider.Name + ".npm2");
            if (!File.Exists(manifest)) throw new FileNotFoundException("Missing SDK manifest", manifest);
            manifests.Add(manifest);
            foreach (var verb in provider.Value.EnumerateArray())
                imports.Add(new(2, verb.GetProperty("alias").GetString()!, provider.Name, verb.GetProperty("symbol").GetString()!));
        }
        if (manifests.Count != 15 || imports.Count != 190)
            throw new FormatException("SDK must contain 15 providers and 190 verbs.");
        HostRefSelection[] policies = [
            OsPolicy("Konsol Yetkisi", "konsol"), OsPolicy("Varlık Yetkisi", "assets"),
            OsPolicy("Kayıt Yetkisi", "save"), OsPolicy("Rastgele Yetkisi", "kripto")
        ];
        return new(manifests.ToArray(), imports.ToArray(), policies);
    }

    private static HostRefSelection OsPolicy(string label, string path) =>
        new(label, "os", path, (AbiRights)3u, new IrType(9, "sandbox", "os"));

    private static AppIr CompactSdkReferences(AppIr program)
    {
        // The resolver receives the complete SDK. A package requests only the
        // platform capabilities and providers referenced in its emitted code.
        var importsUsed = program.Imports.Select(import =>
            import.ProviderKind != 2 || !import.Provider.StartsWith("os.", StringComparison.Ordinal)).ToArray();
        var policiesUsed = program.Policies.Select(policy => policy.HostRoot != "os").ToArray();
        foreach (var instruction in program.Functions.SelectMany(function => function.Code))
        {
            if (instruction.Op == IrOp.CallImport) importsUsed[instruction.X] = true;
            if (instruction.Op == IrOp.HostRef) policiesUsed[instruction.X] = true;
        }
        var imports = SelectUsed(program.Imports, importsUsed, out var importMap);
        var policies = SelectUsed(program.Policies, policiesUsed, out var policyMap);
        foreach (var function in program.Functions)
        {
            for (int i = 0; i < function.Code.Count; ++i)
            {
                var instruction = function.Code[i];
                if (instruction.Op == IrOp.CallImport)
                    function.Code[i] = instruction with { X = importMap[instruction.X] };
                if (instruction.Op == IrOp.HostRef)
                    function.Code[i] = instruction with { X = policyMap[instruction.X] };
            }
        }
        return program with { Imports = imports, Policies = policies };
    }

    private static List<T> SelectUsed<T>(IReadOnlyList<T> entries, bool[] used, out uint[] remap)
    {
        var selected = new List<T>();
        remap = new uint[used.Length];
        for (int i = 0; i < used.Length; ++i)
        {
            if (!used[i]) continue;
            remap[i] = (uint)selected.Count;
            selected.Add(entries[i]);
        }
        return selected;
    }

    [UnmanagedCallersOnly(EntryPoint = "nopen_android_compile")]
    public static int CompileForAndroid(nint directory)
    {
        var path = Marshal.PtrToStringUTF8(directory);
        if (string.IsNullOrEmpty(path)) return 2;
        lock (BuildLock)
        {
            var previousError = Console.Error;
            try
            {
                using var diagnostics = new StringWriter();
                Console.SetError(diagnostics);
                try
                {
                    var (ok, compiled, _) = BuildInternal(path, quiet: true);
                    if (ok && compiled is not null)
                        File.WriteAllText(Path.Combine(path, "result.txt"), Path.GetFileName(compiled.AppPath), Encoding.UTF8);
                    return ok ? 0 : 1;
                }
                catch (Exception error)
                {
                    diagnostics.WriteLine(error.Message);
                    return 1;
                }
                finally
                {
                    File.WriteAllText(Path.Combine(path, "diagnostics.txt"), diagnostics.ToString(), new UTF8Encoding(false));
                }
            }
            catch (Exception)
            {
                return 2;
            }
            finally
            {
                Console.SetError(previousError);
            }
        }
    }
}

internal sealed record AndroidSignature(Emission.AbiCallConvention Convention, Emission.IrParameter? Receiver,
    Emission.IrParameter? Destination, IReadOnlyList<Emission.IrParameter> Explicit);

[JsonSerializable(typeof(AndroidSignature))]
internal partial class AndroidIrJson : JsonSerializerContext;

internal static partial class AndroidNormalization
{
    [LibraryImport("__Internal", EntryPoint = "nopen_unicode_nfc")]
    private static unsafe partial int Compose(byte* input, int size, byte* output, int capacity);

    internal static unsafe string Normalize(string text)
    {
        var input = Encoding.UTF8.GetBytes(text);
        var output = new byte[Math.Max(input.Length, 16)];
        while (true)
        {
            fixed (byte* source = input)
            fixed (byte* destination = output)
            {
                int size = Compose(source, input.Length, destination, output.Length);
                if (size < 0) throw new ArgumentException("Invalid Unicode in source.");
                if (size <= output.Length) return Encoding.UTF8.GetString(output, 0, size);
                output = new byte[size];
            }
        }
    }
}
