package halotukozak.userland

// no wildcard import: `rule`, `Rule` and named productions come from the `Parser` the object extends
import halotukozak.alpaca.{before, lexer, parse, production, resolutions, Parser, ParserCtx, Resolutions, Result, Token}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

val MembersLexer = lexer:
  case "-" => Token["MINUS"]
  case n @ "[0-9]+" => Token["NUM"](n.toInt)
  case "\\s+" => Token.Ignored

object MembersParser extends Parser:
  val Expr: Rule[Int] = rule(
    "minus" { case (Expr(a), MembersLexer.MINUS(_), Expr(b)) => a - b },
    { case MembersLexer.NUM(n) => n.value },
  )
  val root: Rule[Int] = rule:
    case Expr(e) => e

  given Resolutions[MembersParser.type] = resolutions(
    production.minus.before(MembersLexer.MINUS),
  )

final class ParserMembersTest extends AnyFunSuite with Matchers:

  test("rule, Rule and named productions need only the imports of the parser's own types") {
    MembersParser.parse(MembersLexer.tokenize("5 - 2 - 1").getOrThrow) shouldBe Result.Success(ParserCtx.Empty(), 2)
  }
