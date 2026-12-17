package halotukozak
package userland

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.alpaca.*
import halotukozak.alpaca.internal.lexer.LazyReader
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

private case class CheckedCtx(line: Line = Line.Start, numbers: Int = 0) extends LexerCtx

private case class CheckedParserCtx(seen: Int = 0) extends ParserCtx

private given ErrorHandling[CheckedCtx] = ErrorHandling.forLexer(unmatched =>
  if unmatched.peekInput(2) == "/*" then ErrorHandling.Strategy.Stop else ErrorHandling.Strategy.SkipOne,
)

private given ErrorHandling[CheckedParserCtx] = ErrorHandling.forParser(_ => ErrorHandling.Strategy.Stop)

private val CheckedLexer = lexer[CheckedCtx]:
  case "[0-9]+" =>
    ctx.numbers += 1
    Token["NUM"](ctx.numbers)
  case "\\+" => Token["PLUS"]
  case "\\*" => Token["TIMES"]
  case "," => Token["COMMA"]
  case ";" => Token["SEMI"]
  case "!" => Token["BANG"]
  case "@" => Token["AT"]
  case " " => Token.Ignored

private object CheckedParser extends Parser[CheckedParserCtx]:
  val Expr: Rule[Int] = rule(
    "plus" { case (Expr(a), CheckedLexer.PLUS(_), Expr(b)) => a + b },
    "times" { case (Expr(a), CheckedLexer.TIMES(_), Expr(b)) => a * b },
    { case CheckedLexer.NUM(n) =>
      ctx.seen += 1
      n.text.toInt
    },
  )
  val root: Rule[Int] = rule(
    { case Expr(e) => e },
    { case (CheckedLexer.SEMI(_), Expr.SeparatedBy[CheckedLexer.COMMA](es)) => es.size },
    { case (CheckedLexer.BANG(_), CheckedLexer.NUM.List(numbers)) => numbers.size },
    { case (CheckedLexer.AT(_), CheckedLexer.NUM.Option(number)) => number.size },
  )

  given Resolutions[CheckedParser.type] = Resolutions[CheckedParser.type](
    production.plus.before(CheckedLexer.PLUS),
    production.plus.after(CheckedLexer.TIMES),
    production.times.before(CheckedLexer.TIMES, CheckedLexer.PLUS),
  )

/** Code with capture and separation checking can define and run a lexer and a parser. */
final class CaptureCheckingTest extends AnyFunSuite with Matchers:

  private def parse(input: String): Option[Int] =
    CheckedLexer.tokenize(input) match
      case Result.Success(_, lexemes) =>
        CheckedParser.parse(lexemes) match
          case Result.Success(_, value) => Some(value)
          case _ => None
      case _ => None

  test("a parser with resolutions and every EBNF operator runs") {
    parse("1 + 2 * 3") shouldBe Some(7)
    parse("; 1, 2, 3") should not be empty
    parse("! 1 2") shouldBe Some(2)
    parse("@") shouldBe Some(0)
  }

  test("a LazyReader is tokenized, and stays with its caller") {
    val path = java.nio.file.Files.createTempFile("checked", ".txt").nn
    java.nio.file.Files.writeString(path, "1 + 2")
    val reader = LazyReader.from(path)
    try CheckedLexer.tokenize(reader).getOrThrow should have size 3
    finally reader.close()
  }
