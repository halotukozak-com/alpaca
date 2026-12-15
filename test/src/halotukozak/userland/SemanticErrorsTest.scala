package halotukozak
package userland

import halotukozak.alpaca.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

private val SemanticLexer = lexer:
  case n @ "[0-9]+" => Token["NUM"](n.toInt)
  case "\\+" => Token["PLUS"]
  case "\\s+" => Token.Ignored

private case class SemanticTooBig(value: Int)

private case class SemanticCtx(errors: List[SemanticTooBig] = Nil) extends ParserCtx

private object SemanticParser extends Parser[SemanticCtx]:
  val Number: Rule[Int] = rule:
    case SemanticLexer.NUM(n) =>
      if n.value > 10 then ctx.errors :+= SemanticTooBig(n.value)
      n.value

  val root: Rule[Int] = rule(
    { case (root(a), SemanticLexer.PLUS(_), Number(b)) => a + b },
    { case Number(n) => n },
  )

final class SemanticErrorsTest extends AnyFunSuite with Matchers:
  test("a rule collects semantic errors in the context and the parse goes on") {
    val result = SemanticParser.parse(SemanticLexer.tokenize("1 + 20 + 30").getOrThrow)
    result.ctx.errors.shouldBe(List(SemanticTooBig(20), SemanticTooBig(30)))
    result.toOption.shouldBe(Some(51))
  }
