package halotukozak
package userland

import halotukozak.alpaca.*
import halotukozak.commons.raise.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

private val PipeLexer = lexer:
  case n @ "[0-9]+" => Token["NUM"](n.toInt)
  case "\\+" => Token["PLUS"]
  case "\\s+" => Token.Ignored

private object PipeParser extends Parser:
  val root: Rule[Int] = rule(
    { case (root(a), PipeLexer.PLUS(_), PipeLexer.NUM(b)) => a + b.value },
    { case PipeLexer.NUM(n) => n.value },
  )

final class RaisePipelineTest extends AnyFunSuite with Matchers:
  private type Failure = ::[LexerError] | ::[ParserError] | String

  private def run(input: String): Either[Failure, Int] =
    either[Failure, Int]:
      val lexemes = PipeLexer.tokenize(input).!!
      val sum = PipeParser.parse(lexemes).!!
      Option(sum).filter(_ < 100).toRight("too big").!!

  test("the stages of a pipeline raise into one scope") {
    run("1 + 2 + 3").shouldBe(Right(6))
  }

  test("a lexer error stops the pipeline") {
    run("1 + ?").left.map(_.isInstanceOf[::[?]]).shouldBe(Left(true))
  }

  test("a later stage raises its own error type") {
    run("50 + 60").shouldBe(Left("too big"))
  }
