import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.antlr.v4.runtime.Token;

/** Emits Rust source from a Diana parse tree */
public class RustVisitor extends DianaAeginaBaseVisitor<Void> {

  private static final String INDENT = "    ";

  // gfx_main window settings (winit + wgpu)
  private static final int GFX_WIDTH = 1152;
  private static final int GFX_HEIGHT = 648;
  private static final String GFX_BACKGROUND = "gfx_runtime::DARKBLUE";

  // Rust module appended to programs that use gfx_main (jantlr/rust, on the classpath)
  private static final String GFX_RUNTIME = "/gfx_runtime.rs";

  /** Built-in functions and their named arguments, in the order they must be given */
  private static final Map<String, List<String>> BUILTINS =
      Map.of("print_line", List.of("s"), "gfx_close_after", List.of("ms"));

  /** Number types a value can be cast to with `as` (a value can also be cast to str) */
  private static final Set<String> NUMBER_TYPES =
      Set.of(
          "i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize",
          "f32", "f64");

  private final StringBuilder out = new StringBuilder();
  private int depth = 0;
  private boolean usesGfx = false;
  private boolean closeAfterSeen = false;

  /** Type of every `val` in scope: str, i32, u32, ... */
  private final Map<String, String> vals = new HashMap<>();

  /** All functions, then the gfx runtime module if any of them needs it */
  @Override
  public Void visitFile(DianaAeginaParser.FileContext ctx) {
    // gfx_main is Rust's `main`, so it clashes with a plain `main`
    Map<String, Integer> defined = new HashMap<>();
    for (var fn : ctx.function()) {
      String name = rustName(fn);
      Integer first = defined.putIfAbsent(name, fn.start.getLine());
      if (first != null) {
        throw CompileError.at(fn, "function '" + name + "' already defined on line " + first);
      }
    }

    ctx.function().forEach(this::visit);
    if (usesGfx) {
      blank();
      out.append(resource(GFX_RUNTIME));
    }
    return null;
  }

  /** `name di ... do name` -> fn name() { ... } */
  @Override
  public Void visitFunction(DianaAeginaParser.FunctionContext ctx) {
    expectEnd(ctx, rustName(ctx));
    switch (ctx.header()) {
      case DianaAeginaParser.PlainHeaderContext h -> line("fn " + h.name.getText() + "() {");
      // `gfx_main as title di ... do main` -> fn main() that opens a window first
      case DianaAeginaParser.GfxHeaderContext h -> {
        usesGfx = true;
        line("fn main() {");
        depth++;
        line(
            String.format(
                "let mut gfx_window = gfx_runtime::GfxWindow::open(\"%s\", %d, %d);",
                h.title.getText(), GFX_WIDTH, GFX_HEIGHT));
        depth--;
      }
      default -> throw CompileError.at(ctx, "unknown header: " + ctx.header().getText());
    }

    block(ctx.statement());
    line("}");
    return null;
  }

  /**
   * call <function> [with name: value, ...] [with di ... do <function>]: checks the arguments
   * against the function's parameters, then emits the built-in
   */
  @Override
  public Void visitCall(DianaAeginaParser.CallContext ctx) {
    String name = ctx.name.getText();
    List<String> params = BUILTINS.get(name);
    if (params == null) {
      throw CompileError.at(ctx.name, "unknown function '" + name + "'");
    }
    List<DianaAeginaParser.ArgContext> args = ctx.args() == null ? List.of() : ctx.args().arg();
    for (int i = 0; i < Math.max(args.size(), params.size()); i++) {
      if (i >= args.size()) {
        throw CompileError.at(ctx, name + " is missing argument '" + params.get(i) + "'");
      }
      String given = args.get(i).name.getText();
      if (i >= params.size() || !given.equals(params.get(i))) {
        throw CompileError.at(
            args.get(i), name + " expects " + String.join(", ", params) + ", got '" + given + "'");
      }
    }

    boolean hasBody = ctx.DI() != null;
    if (hasBody && !name.equals("gfx_close_after")) {
      throw CompileError.at(ctx.DI().getSymbol(), name + " does not take a 'with di' body");
    }
    if (hasBody) {
      expectEnd("body of " + name, name, ctx.end);
    }

    switch (name) {
      case "print_line" -> printLine(args.get(0).value);
      case "gfx_close_after" -> closeAfter(ctx, args.get(0).value);
      default -> throw CompileError.at(ctx.name, "unknown function '" + name + "'");
    }
    return null;
  }

  /**
   * call print_line with s: "..."_str -> println!("..."); with s: x as str -> println!("{}", x)
   * (the cast to str is folded into the format string); with s: x -> println!("{}", x)
   */
  private void printLine(DianaAeginaParser.ExprContext s) {
    requireStr(s, "s");
    if (s instanceof DianaAeginaParser.StrExprContext) {
      line("println!(" + rust(s) + ");");
    } else if (s instanceof DianaAeginaParser.CastExprContext c) {
      line("println!(\"{}\", " + rust(c.expr()) + ");");
    } else {
      line("println!(\"{}\", " + rust(s) + ");");
    }
  }

  /** val x to 10_i32 -> let x = 10i32; */
  @Override
  public Void visitValDecl(DianaAeginaParser.ValDeclContext ctx) {
    vals.put(ctx.ID().getText(), type(ctx.expr()));
    line("let " + ctx.ID().getText() + " = " + rust(ctx.expr()) + ";");
    return null;
  }

  /**
   * call gfx_close_after with ms: 1_250_u32 [with di ... do gfx_close_after] -> frame loop that
   * runs the body once the time is up, and exits
   */
  private void closeAfter(DianaAeginaParser.CallContext ctx, DianaAeginaParser.ExprContext ms) {
    // It opens the frame loop, so it must sit directly in gfx_main, and only once
    boolean topLevelOfGfxMain =
        ctx.getParent().getParent() instanceof DianaAeginaParser.FunctionContext fn
            && fn.header() instanceof DianaAeginaParser.GfxHeaderContext;
    if (!topLevelOfGfxMain) {
      throw CompileError.at(ctx, "gfx_close_after must be a top-level statement of gfx_main");
    }
    if (closeAfterSeen) {
      throw CompileError.at(ctx, "gfx_main can only have one gfx_close_after");
    }
    closeAfterSeen = true;
    if (!(ms instanceof DianaAeginaParser.IntExprContext i)
        || !i.INT().getText().endsWith("_u32")) {
      throw CompileError.at(
          ms, "ms must be a u32 literal like 1_250_u32, got '" + ms.getText() + "'");
    }
    BigInteger millis = intValue(i.INT().getText());
    if (millis.bitLength() > 32) {
      throw CompileError.at(ms, "ms does not fit in u32: '" + ms.getText() + "'");
    }

    line("let gfx_start_time = std::time::Instant::now();");
    blank();
    line("loop {");
    depth++;
    line("gfx_window.clear_background(" + GFX_BACKGROUND + ");");
    blank();
    line("if gfx_start_time.elapsed() >= std::time::Duration::from_millis(" + millis + ") {");
    block(ctx.statement());
    depth++;
    line("break;");
    depth--;
    line("}");
    blank();
    line("if !gfx_window.next_frame() {");
    depth++;
    line("return;");
    depth--;
    line("}");
    depth--;
    line("}");
  }

  /** Emits an indented block; a `val` declared in it is not visible after it */
  private void block(List<DianaAeginaParser.StatementContext> statements) {
    Map<String, String> outer = Map.copyOf(vals);
    depth++;
    statements.forEach(this::visit);
    depth--;
    vals.clear();
    vals.putAll(outer);
  }

  private void line(String text) {
    out.append(INDENT.repeat(depth)).append(text).append('\n');
  }

  private void blank() {
    out.append('\n');
  }

  /** `do <name>` must repeat the function's name (`main` for gfx_main) */
  private static void expectEnd(DianaAeginaParser.FunctionContext ctx, String name) {
    expectEnd("function '" + name + "'", name, ctx.end);
  }

  private static void expectEnd(String what, String name, Token end) {
    if (!name.equals(end.getText())) {
      throw CompileError.at(
          end, what + " must be closed with 'do " + name + "', not 'do " + end.getText() + "'");
    }
  }

  private static String rustName(DianaAeginaParser.FunctionContext fn) {
    return fn.header() instanceof DianaAeginaParser.PlainHeaderContext h
        ? h.name.getText()
        : "main";
  }

  private String rust(DianaAeginaParser.ExprContext expr) {
    return switch (expr) {
      // "..."_str -> "..."
      case DianaAeginaParser.StrExprContext s -> s.STR().getText().replaceFirst("_str$", "");
      // 10_i32 -> 10i32, 1_250_u32 -> 1250u32
      case DianaAeginaParser.IntExprContext i -> i.INT().getText().replace("_", "");
      case DianaAeginaParser.IdExprContext id -> id.ID().getText();
      // x as str -> x.to_string(); x as i64 -> x as i64
      case DianaAeginaParser.CastExprContext c -> {
        String target = type(c);
        String inner = rust(c.expr());
        if (!(c.expr() instanceof DianaAeginaParser.IdExprContext)) {
          inner = "(" + inner + ")";
        }
        yield target.equals("str") ? inner + ".to_string()" : inner + " as " + target;
      }
      default -> throw CompileError.at(expr, "unknown expression: " + expr.getText());
    };
  }

  /** The type of a value: str, or a number type like i32 */
  private String type(DianaAeginaParser.ExprContext expr) {
    return switch (expr) {
      case DianaAeginaParser.StrExprContext s -> "str";
      case DianaAeginaParser.IntExprContext i -> suffix(i.INT().getText());
      case DianaAeginaParser.IdExprContext id -> {
        String t = vals.get(id.ID().getText());
        if (t == null) {
          throw CompileError.at(id, "unknown value '" + id.ID().getText() + "'");
        }
        yield t;
      }
      case DianaAeginaParser.CastExprContext c -> {
        String from = type(c.expr());
        String to = c.type.getText();
        boolean toNumber = NUMBER_TYPES.contains(to);
        if (!to.equals("str") && !toNumber) {
          throw CompileError.at(
              c.type, "cannot cast to '" + to + "', expected str or a number type like i32");
        }
        if (toNumber && !NUMBER_TYPES.contains(from)) {
          throw CompileError.at(c, "cannot cast " + from + " to " + to);
        }
        yield to;
      }
      default -> throw CompileError.at(expr, "unknown expression: " + expr.getText());
    };
  }

  /** 10_i32 -> i32 */
  private static String suffix(String literal) {
    return literal.substring(literal.lastIndexOf('_') + 1);
  }

  /** Fails unless the value is a str; every other type can be cast to one */
  private void requireStr(DianaAeginaParser.ExprContext value, String arg) {
    String actual = type(value);
    if (!actual.equals("str")) {
      throw CompileError.at(
          value,
          String.format(
              "%s must be str, got %s '%s' (cast it with 'as str')", arg, actual, value.getText()));
    }
  }

  /** 1_250_u32 -> 1250 (drops the suffix and digit separators) */
  private static BigInteger intValue(String literal) {
    return new BigInteger(literal.substring(0, literal.lastIndexOf('_')).replace("_", ""));
  }

  private static String resource(String name) {
    try (InputStream in = RustVisitor.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new IllegalStateException("missing resource: " + name);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public String getOutput() {
    return out.toString();
  }
}
