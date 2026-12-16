import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;

/** A Diana error at a source position: reported as `line:col: message` */
public class CompileError extends RuntimeException {

  public CompileError(String message) {
    super(message);
  }

  public CompileError(int line, int col, String message) {
    super(line + ":" + (col + 1) + ": " + message);
  }

  public static CompileError at(Token token, String message) {
    return new CompileError(token.getLine(), token.getCharPositionInLine(), message);
  }

  public static CompileError at(ParserRuleContext ctx, String message) {
    return at(ctx.start, message);
  }

  /** Stops the lexer and parser at the first error instead of printing it and carrying on */
  public static final BaseErrorListener LISTENER =
      new BaseErrorListener() {
        @Override
        public void syntaxError(
            Recognizer<?, ?> recognizer,
            Object offendingSymbol,
            int line,
            int col,
            String msg,
            RecognitionException e) {
          if (recognizer instanceof Lexer lexer) {
            throw lexerError(lexer, line, col);
          }
          throw new CompileError(line, col, msg);
        }
      };

  private static final String ALLOWED = "only lowercase a-z, digits 0-9 and '_' are allowed";
  private static final String ALLOWED_CODE =
      "only lowercase a-z, digits 0-9 and '_' are allowed, plus ':' and ',' in call arguments";

  /** Explains which character the lexer could not use, pointing at that exact character */
  private static CompileError lexerError(Lexer lexer, int line, int col) {
    CharStream in = lexer.getInputStream();
    int start = lexer._tokenStartCharIndex;
    if (charAt(in, start).matches("[0-9]")) {
      return new CompileError(line, col, "a number needs a type suffix, like 10_i32 or 1_250_u32");
    }
    if (!charAt(in, start).equals("\"")) {
      return new CompileError(
          line, col, "character " + show(charAt(in, start)) + " is not allowed: " + ALLOWED_CODE);
    }

    // A string: find the first character that breaks "[a-z0-9_]*"_str (strings are one line)
    int i = start + 1;
    while (i < in.size() && charAt(in, i).matches("[a-z0-9_]")) {
      i++;
    }
    int at = col + (i - start);
    if (i >= in.size() || charAt(in, i).matches("[\r\n]")) {
      return new CompileError(
          line, col, "unterminated string: strings are written \"...\"_str on one line");
    }
    if (charAt(in, i).equals("\"")) {
      return new CompileError(line, at, "a string must end with \"_str");
    }
    return new CompileError(
        line, at, "character " + show(charAt(in, i)) + " is not allowed in a string: " + ALLOWED);
  }

  private static String charAt(CharStream in, int i) {
    return in.getText(Interval.of(i, i));
  }

  /** 'x', or U+XXXX for characters you cannot see (spaces, tabs, a BOM, ...) */
  private static String show(String c) {
    int cp = c.codePointAt(0);
    return Character.isISOControl(cp)
            || Character.isWhitespace(cp)
            || Character.isSpaceChar(cp)
            || Character.getType(cp) == Character.FORMAT
        ? String.format("U+%04X", cp)
        : "'" + c + "'";
  }
}
