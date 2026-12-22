using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json.Serialization;

namespace Nopen.Compiler;

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase, PropertyNameCaseInsensitive = true)]
[JsonSerializable(typeof(ProjectManifest))]
internal partial class AndroidManifestJson : JsonSerializerContext;

internal static partial class ProjectCli
{
    private static readonly object BuildLock = new();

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
