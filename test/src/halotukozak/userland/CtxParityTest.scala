package halotukozak.userland

import halotukozak.alpaca.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

// the same scenarios against a lexer and a parser context: both engines should treat their context alike

final case class LexerParityCtx(count: Int = 0, var total: Int = 0) extends LexerCtx

val CountingLexer = lexer[LexerParityCtx]:
  case "a" =>
    ctx.count += 1
    ctx.total += 1
    Token["A"]
  case "\\s+" => Token.Ignored

final case class ParserParityCtx(count: Int = 0, var total: Int = 0) extends ParserCtx

val ParityTokens = lexer:
  case "a" => Token["A"]
  case "\\s+" => Token.Ignored

object CountingParser extends Parser[ParserParityCtx]:
  val Item: Rule[Int] = rule:
    case ParityTokens.A(_) =>
      ctx.count += 1
      ctx.total += 1
      ctx.count
  val root: Rule[List[Int]] = rule:
    case Item.List(items) => items

final class CtxParityTest extends AnyFunSuite with Matchers:

  private def lexed(input: String) = CountingLexer.tokenize(input)
  private def parsed(input: String) = CountingParser.parse(ParityTokens.tokenize(input).getOrThrow)

  test("a val field assigned by each rule or action accumulates in the final context") {
    lexed("a a a").ctx shouldBe LexerParityCtx(count = 3, total = 3)
    parsed("a a a").ctx shouldBe ParserParityCtx(count = 3, total = 3)
  }

  test("a var field assigned by each rule or action accumulates in the final context") {
    lexed("a a a").ctx.total shouldBe 3
    parsed("a a a").ctx.total shouldBe 3
  }

  test("a rule or action reads the assignments of the ones before it") {
    lexed("a a a").getOrThrow.map(_.count) shouldBe List(1, 2, 3)
    parsed("a a a").getOrThrow shouldBe List(1, 2, 3)
  }

  test("each run starts from the initial context") {
    lexed("a a a").ctx shouldBe lexed("a a a").ctx
    parsed("a a a").ctx shouldBe parsed("a a a").ctx
    lexed("a").ctx shouldBe LexerParityCtx(count = 1, total = 1)
    parsed("a").ctx shouldBe ParserParityCtx(count = 1, total = 1)
  }
