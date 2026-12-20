import com.sun.source.util.JavacTask;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/** This trusted helper is executed. The submitted text is only parsed, never compiled or run. */
class LintJavaSnippet {
    public static void main(String[] args) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            System.err.println("A full JDK is required.");
            System.exit(3);
        }
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        String text = Files.readString(Path.of(args[0]));
        JavaFileObject source = new SimpleJavaFileObject(URI.create("string:///Snippet.java"), JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return text; }
        };
        var task = (JavacTask) compiler.getTask(null, null, diagnostics, List.of("-proc:none"), null, List.of(source));
        task.parse();
        boolean errors = false;
        for (var diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) errors = true;
            System.out.println(diagnostic.getKind() + " line " + diagnostic.getLineNumber() + ", column "
                    + diagnostic.getColumnNumber() + ": " + diagnostic.getMessage(Locale.ROOT));
        }
        if (errors) System.exit(2);
        System.out.println("Java parser accepted the complete source unit.");
    }
}
