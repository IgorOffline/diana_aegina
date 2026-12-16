import java.nio.file.{Files, Path, Paths}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*

/** For every `<name>.sha256`, checks each `<name>.<ext>` file next to it
  * (e.g. `hello_world.rs` and `hello_world.gen.rs`) against that hash
  *
  * Usage: Main [dir]   (default: ../antlr_output)
  * Exit code 0 when every file matches, 1 otherwise
  */
@main def Main(args: String*): Unit =
  val dir = Paths.get(args.headOption.getOrElse("../antlr_output"))

  val shaFiles = list(dir).filter(_.getFileName.toString.endsWith(".sha256"))
  if shaFiles.isEmpty then
    System.err.println(s"No .sha256 files found in $dir")
    sys.exit(1)

  val rows = shaFiles.flatMap(checkAll)
  printTable(rows)

  val failed = rows.count(_.status != "OK")
  println(s"\n${rows.size - failed}/${rows.size} OK")
  sys.exit(if failed == 0 then 0 else 1)

/** One output line: status, file name, details (hash or reason) */
case class Row(status: String, file: String, detail: String)

val Gap = " " * 4

/** Prints rows as columns, each padded to its widest cell plus a 4-space gap */
def printTable(rows: List[Row]): Unit =
  val statusWidth = rows.map(_.status.length).max
  val fileWidth = rows.map(_.file.length).max
  for r <- rows do
    println(r.status.padTo(statusWidth, ' ') + Gap + r.file.padTo(fileWidth, ' ') + Gap + r.detail)

def list(dir: Path): List[Path] =
  Files.list(dir).iterator.asScala
    .filter(Files.isRegularFile(_))
    .toList
    .sortBy(_.getFileName.toString)

def checkAll(shaFile: Path): List[Row] =
  val name = shaFile.getFileName.toString.stripSuffix(".sha256")
  // Accept both a bare hash and `sha256sum` output ("<hash>  <file>")
  val expected = Files.readString(shaFile).trim.split("\\s+").head.toLowerCase

  val targets = list(shaFile.getParent).filter { p =>
    val f = p.getFileName.toString
    f.startsWith(s"$name.") && f != shaFile.getFileName.toString
  }

  if targets.isEmpty then
    List(Row("MISSING", shaFile.getFileName.toString, s"(no $name.* file to check)"))
  else targets.map(check(_, expected))

def check(file: Path, expected: String): Row =
  val actual = sha256(file)
  val name = file.getFileName.toString
  if actual == expected then Row("OK", name, actual)
  else Row("MISMATCH", name, s"$actual (expected $expected)")

def sha256(file: Path): String =
  MessageDigest.getInstance("SHA-256")
    .digest(Files.readAllBytes(file))
    .map(b => f"${b & 0xff}%02x")
    .mkString
