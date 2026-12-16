import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;

public class Main {
  public static void main(String[] args) throws Exception {
    if (args.length == 0) {
      System.err.println("usage: Main <input.diana> [output.rs]");
      System.exit(2);
    }
    String inPath = args[0];
    String outPath = args.length > 1 ? args[1] : null;

    String rust;
    try {
      rust = compile(CharStreams.fromString(readUtf8(Path.of(inPath)), inPath));
    } catch (CompileError e) {
      System.err.println(inPath + ":" + e.getMessage());
      System.exit(1);
      return;
    }

    if (outPath == null) {
      System.out.print(rust);
    } else {
      Files.writeString(Path.of(outPath), rust, StandardCharsets.UTF_8);
      System.out.println("wrote " + outPath);
    }
  }

  /** Reads the file as UTF-8, rejecting invalid bytes instead of replacing them with U+FFFD */
  static String readUtf8(Path path) throws IOException {
    ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(path));
    CharBuffer out = CharBuffer.allocate(in.remaining());
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    CoderResult result = decoder.decode(in, out, true);
    if (result.isError()) {
      throw new CompileError("byte " + in.position() + ": file is not valid UTF-8");
    }
    decoder.flush(out);
    return out.flip().toString();
  }

  static String compile(CharStream input) {
    DianaAeginaLexer lexer = new DianaAeginaLexer(input);
    lexer.removeErrorListeners();
    lexer.addErrorListener(CompileError.LISTENER);

    DianaAeginaParser parser = new DianaAeginaParser(new CommonTokenStream(lexer));
    parser.removeErrorListeners();
    parser.addErrorListener(CompileError.LISTENER);
    ParseTree tree = parser.file();

    RustVisitor visitor = new RustVisitor();
    visitor.visit(tree);
    return visitor.getOutput();
  }
}
