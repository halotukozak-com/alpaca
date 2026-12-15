package halotukozak
package userland

import language.experimental.captureChecking

import halotukozak.alpaca.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

private val CaptureLexer = lexer:
  case n @ "[0-9]+" => Token["NUM"](n.toInt)

private object CaptureParser extends Parser:
  val seen = scala.collection.mutable.ArrayBuffer.empty[Int]

  val root: Rule[Int] = rule:
    case CaptureLexer.NUM(n) =>
      seen += n.value
      n.value

final class ActionCaptureTest extends AnyFunSuite with Matchers:
  test("an action can capture state from outside") {
    CaptureParser.parse(CaptureLexer.tokenize("7").getOrThrow).getOrThrow shouldBe 7
    CaptureParser.seen.toList shouldBe List(7)
  }
