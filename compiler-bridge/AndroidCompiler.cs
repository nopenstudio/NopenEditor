using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Nopen.Compiler.Emission;
using Nopen.Compiler.Syntax;
using Nopen.Compiler.V07;
using NopenUI;

namespace Nopen.Compiler;

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase, PropertyNameCaseInsensitive = true)]
[JsonSerializable(typeof(ProjectManifest))]
internal partial class AndroidManifestJson : JsonSerializerContext;

internal static partial class ProjectCli
{
    private static readonly object BuildLock = new();
    private sealed record SdkBindings(string[] Manifests, ImportSelection[] Imports,
        ImportSelection[] EntryImports, HostRefSelection[] HostRefs);

    private static SdkBindings ReadAndroidSdk(string projectDir)
    {
        var sdk = Path.Combine(projectDir, "nopen-sdk");
        var catalog = Path.Combine(sdk, "api4.editor.json");
        if (!File.Exists(catalog))
            return new([], [], [], []);
        using var document = JsonDocument.Parse(File.ReadAllBytes(catalog));
        var manifests = new List<string>();
        var imports = new List<ImportSelection>();
        foreach (var provider in document.RootElement.GetProperty("providers").EnumerateObject())
        {
            if (!provider.Name.StartsWith("os.", StringComparison.Ordinal) ||
                provider.Name.Length == 3 ||
                provider.Name.EndsWith('.') ||
                provider.Name.Contains("..", StringComparison.Ordinal) ||
                provider.Name.Skip(3).Any(c => c is not ((>= 'a' and <= 'z') or '.')))
                throw new FormatException("Invalid SDK provider: " + provider.Name);
            var manifest = Path.Combine(sdk, provider.Name + ".npm2");
            if (!File.Exists(manifest)) throw new FileNotFoundException("Missing SDK manifest", manifest);
            manifests.Add(manifest);
            foreach (var verb in provider.Value.EnumerateArray())
                imports.Add(new(2, verb.GetProperty("alias").GetString()!, provider.Name, verb.GetProperty("symbol").GetString()!));
        }
        if (manifests.Count != 20 || imports.Count != 273)
            throw new FormatException($"SDK must contain 20 providers and 273 verbs (got {manifests.Count}/{imports.Count}).");
        List<HostRefSelection> policies = [
            OsPolicy("Konsol Yetkisi", "konsol"), OsPolicy("Varlık Yetkisi", "assets"),
            OsPolicy("Kayıt Yetkisi", "save"), OsPolicy("Rastgele Yetkisi", "kripto"),
            OsPolicy("Ağ Yetkisi", "ag", "ag"),
            OsPolicy("Dizin Yetkisi", "dosya.sistem", "dosya sistemi"),
            OsPolicy("Süreç Yetkisi", "süreç", "süreç"),
            OsPolicy("Uçbirim Yetkisi", "uçbirim", "uçbirim"),
            OsPolicy("Üs Yetkisi", "üs", "üs")
        ];
        var platform = Path.Combine(sdk, "nopen.ui.tree.npm2");
        bool documentEntry = File.Exists(Path.Combine(sdk, ".document"));
        if (documentEntry)
        {
            manifests.Add(platform);
            foreach (var name in new[] { "düğüm", "olay", "girdi", "ekle", "temizle", "yenile",
                         "adlı girdi", "adlı ekle", "adlı temizle" })
                imports.Add(new(2, "Köprü." + name, "nopen.ui.tree", name));
            policies.Add(PlatformPolicy("Ekran Yetkisi", "ne", "ekran"));
        }
        if (File.Exists(Path.Combine(sdk, ".notifications")))
        {
            manifests.Add(Path.Combine(sdk, "nopen.android.npm2"));
            policies.Add(PlatformPolicy("Bildirim Yetkisi", "android", "bildirim"));
        }
        var entryImports = documentEntry
            ? imports.Where(import => !import.Local.StartsWith("Metin.", StringComparison.Ordinal)).ToArray()
            : imports.ToArray();
        return new(manifests.ToArray(), imports.ToArray(), entryImports, policies.ToArray());
    }

    private static HostRefSelection PlatformPolicy(string label, string root, string path) =>
        new(label, root, path, (AbiRights)1u, new IrType(9, path, root));

    private static void PreparePlatformDocument(string projectDir)
    {
        var metadata = JsonSerializer.Deserialize(File.ReadAllBytes(Path.Combine(projectDir, "nopen.project.json")),
            AndroidManifestJson.Default.ProjectManifest);
        if (metadata?.Entry is not { } entry) return;
        var full = Path.GetFullPath(Path.Combine(projectDir, entry));
        if (!IsWithinRoot(full, projectDir, allowEqual: false) || !File.Exists(full)) return;
        var source = File.ReadAllBytes(full);
        var sourceText = Encoding.UTF8.GetString(source);
        if (!sourceText.Contains("\"arayüz\"", StringComparison.Ordinal) &&
            !sourceText.Contains("\"bildirim\"", StringComparison.Ordinal)) return;
        var parsed = V07Parser.Parse(SourceText.FromUtf8(source, Path.GetFileName(entry)));
        var imports = parsed.Statements.OfType<V07LibraryImportStmt>().Select(statement => statement.Module)
            .ToHashSet(StringComparer.Ordinal);
        var sdk = Path.Combine(projectDir, "nopen-sdk");
        if (imports.Contains("bildirim") && File.Exists(Path.Combine(sdk, "nopen.android.npm2")))
            File.WriteAllText(Path.Combine(sdk, ".notifications"), "");
        var uiSource = Path.Combine(sdk, "arayuz.ns");
        if (!imports.Contains("arayüz") || !File.Exists(uiSource) || !parsed.Statements.OfType<V07ObjectDeclStmt>().Any())
            return;
        var prepared = DocumentCompiler.Prepare(File.ReadAllBytes(uiSource), source, Path.GetFileName(entry),
            AndroidNormalization.Normalize);
        File.WriteAllText(full, prepared, new UTF8Encoding(false));
        File.WriteAllText(Path.Combine(sdk, ".document"), "");
    }

    private static void RegisterPrecompiledLibraries(string realLibsDir, string projectDir,
        List<string> libOutputs, List<ImportSelection> entryImports)
    {
        var nblFiles = Directory.EnumerateFiles(realLibsDir, "*.nbl", SearchOption.TopDirectoryOnly)
            .OrderBy(p => Path.GetFileName(p), StringComparer.Ordinal)
            .ToArray();
        foreach (var nblFile in nblFiles)
        {
            var realNbl = ResolveRealPath(nblFile);
            if (realNbl is null ||
                !IsWithinRoot(realNbl, realLibsDir, allowEqual: false) ||
                !IsWithinRoot(realNbl, projectDir, allowEqual: false))
                throw new InvalidOperationException($"Library package '{nblFile}' resolves outside project directory.");
            var catalog = PackageCatalog.ReadLibrary(realNbl);
            if (!libOutputs.Contains(realNbl, StringComparer.Ordinal)) libOutputs.Add(realNbl);
            foreach (var exportName in catalog.Exports.Keys.OrderBy(k => k, StringComparer.Ordinal))
            {
                entryImports.Add(new ImportSelection(1, $"{catalog.Module}.{exportName}", catalog.Module, exportName));
                if (catalog.Module == "bildirim" && exportName.Contains(' '))
                    entryImports.Add(new ImportSelection(1, exportName, catalog.Module, exportName));
            }
        }
    }

    private static HostRefSelection OsPolicy(string label, string path, string nominal = "sandbox") =>
        new(label, "os", path, (AbiRights)3u, new IrType(9, nominal, "os"));

    private static AppIr CompactSdkReferences(AppIr program)
    {
        // The resolver receives the complete SDK and installed .nbl exports. A package requests only
        // the platform capabilities, providers, and library imports referenced in its emitted code.
        var importsUsed = program.Imports.Select(import =>
            import.ProviderKind != 1 &&
            (import.ProviderKind != 2 || !import.Provider.StartsWith("os.", StringComparison.Ordinal))).ToArray();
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

    [UnmanagedCallersOnly(EntryPoint = "nopen_android_inspect_library")]
    public static int InspectLibraryForAndroid(nint directory)
    {
        var path = Marshal.PtrToStringUTF8(directory);
        if (string.IsNullOrEmpty(path)) return 2;
        try
        {
            var library = PackageCatalog.ReadLibrary(Path.Combine(path, "library.nbl"));
            var declarations = library.TemplateSource?.Parse(0).Statements ?? [];
            using var file = File.Create(Path.Combine(path, "catalog.json"));
            using var json = new Utf8JsonWriter(file);
            json.WriteStartObject();
            json.WriteString("module", library.Module);
            json.WriteStartArray("exports");
            foreach (var name in library.Exports.Keys) json.WriteStringValue(name);
            json.WriteEndArray();
            json.WriteStartArray("templates");
            foreach (var declaration in declarations.OfType<V07ObjectDeclStmt>())
            {
                json.WriteStartObject();
                json.WriteString("name", declaration.RawName);
                if (declaration.DeclaredType is { } type) json.WriteString("base", type.RawName);
                json.WriteStartArray("verbs");
                foreach (var verb in (declaration.Body ?? []).OfType<V07CallableDeclStmt>())
                    json.WriteStringValue(verb.RawName);
                json.WriteEndArray();
                json.WriteEndObject();
            }
            json.WriteEndArray();
            json.WriteEndObject();
            return 0;
        }
        catch (Exception)
        {
            return 1;
        }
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
                    PreparePlatformDocument(path);
                    var (ok, compiled, _) = BuildInternal(path, quiet: true, strict: false);
                    if (ok && compiled is not null)
                        File.WriteAllText(Path.Combine(path, "result.txt"), Path.GetFileName(compiled.AppPath), Encoding.UTF8);
                    return ok ? 0 : 1;
                }
                catch (SourceException error)
                {
                    var d = error.Diagnostic;
                    var location = $"{d.SourceName}:{d.Span.Start.Line}:{d.Span.Start.Column}";
                    diagnostics.WriteLine($"{location}: source {d.Code}: {d.Message}");
                    return 1;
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
