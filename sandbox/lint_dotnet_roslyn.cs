using System;
using System.Linq;
using System.Text;
using System.Text.Json;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;

internal static class DotnetSnippetRoslyn
{
    public static int Main()
    {
        Console.InputEncoding = new UTF8Encoding(false, true);
        Console.OutputEncoding = new UTF8Encoding(false);
        var source = Console.In.ReadToEnd();
        var tree = CSharpSyntaxTree.ParseText(source, new CSharpParseOptions(LanguageVersion.Latest));
        var diagnostics = tree.GetDiagnostics().Where(d => d.Severity >= DiagnosticSeverity.Warning)
            .Take(50).Select(d => {
                var start = d.Location.GetLineSpan().StartLinePosition;
                return new {
                    code = d.Id,
                    severity = d.Severity.ToString().ToLowerInvariant(),
                    line = start.Line + 1,
                    column = start.Character + 1,
                    message = d.GetMessage(System.Globalization.CultureInfo.InvariantCulture)
                };
            }).ToArray();
        string? formatted = null;
        if (!diagnostics.Any(d => d.severity == "error"))
        {
            // Preserve source tokens and allow the syntax tree to handle whitespace and indentation.
            var root = tree.GetRoot();
            var normal = root.NormalizeWhitespace(indentation: "    ", eol: "\n", elasticTrivia: false);
            // Decline a preview if normalizing changes the lexical or syntactic meaning.
            var candidate = normal.ToFullString().TrimEnd() + (source.Length > 0 ? "\n" : "");
            var reparsed = CSharpSyntaxTree.ParseText(candidate, new CSharpParseOptions(LanguageVersion.Latest));
            if (root.IsEquivalentTo(reparsed.GetRoot(), topLevel: false) &&
                SignificantTokens(root).SequenceEqual(SignificantTokens(reparsed.GetRoot())) &&
                SignificantTrivia(root).SequenceEqual(SignificantTrivia(reparsed.GetRoot())) &&
                !reparsed.GetDiagnostics().Any(d => d.Severity == DiagnosticSeverity.Error))
                formatted = candidate;
        }
        Console.Write(JsonSerializer.Serialize(new {diagnostics, formatted}));
        return 0;
    }
    private static System.Collections.Generic.IEnumerable<string> SignificantTokens(SyntaxNode node) =>
        node.DescendantTokens().Select(token => token.Text);

    private static System.Collections.Generic.IEnumerable<string> SignificantTrivia(SyntaxNode node) =>
        node.DescendantTrivia().Where(trivia => !trivia.IsKind(SyntaxKind.WhitespaceTrivia) &&
                                                !trivia.IsKind(SyntaxKind.EndOfLineTrivia))
              .Select(trivia => trivia.ToFullString());
}
