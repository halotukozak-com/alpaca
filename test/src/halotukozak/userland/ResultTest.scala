package halotukozak.userland

import halotukozak.alpaca.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

final class ResultTest extends AnyFunSuite with Matchers:

  private final case class MyError(code: Int) extends AlpacaError:
    def message: String = s"error $code"

  private val success: Result[String, MyError, Int] = Result.Success("ctx", 1)
  private val failure: Result[String, MyError, Int] = Result.Failure("ctx", Some(1), ::(MyError(1), List(MyError(2))))

  test("a success gives its value") {
    success.ctx shouldBe "ctx"
    success.toOption shouldBe Some(1)
    success.toEither shouldBe Right(1)
  }

  test("a failure gives its errors, and a recovered value only by matching") {
    failure.ctx shouldBe "ctx"
    failure.toOption shouldBe None
    failure.toEither shouldBe Left(List(MyError(1), MyError(2)))
    failure match
      case Result.Failure(_, recovered, _) => recovered shouldBe Some(1)
      case Result.Success(_, _) => fail("expected a failure")
  }

  test("partial gives the value of a success or a recovered one, and toOption stays strict") {
    success.partial shouldBe Some(1)
    failure.partial shouldBe Some(1)
    failure.toOption shouldBe None
    Result.Failure("ctx", None, ::(MyError(1), Nil)).partial shouldBe None
  }

  test("map, flatMap and fold") {
    success.map(_ + 1) shouldBe Result.Success("ctx", 2)
    failure.map(_ + 1) shouldBe Result.Failure("ctx", Some(2), ::(MyError(1), List(MyError(2))))
    success.flatMap(value => Result.Success("other", value.toString)) shouldBe Result.Success("other", "1")
    success.flatMap(_ => failure) shouldBe failure
    failure.flatMap(value => Result.Success("ctx", value + 1)) shouldBe
      Result.Failure("ctx", None, ::(MyError(1), List(MyError(2))))
    success.fold(_ + 1, _.size) shouldBe 2
    failure.fold(_ + 1, _.size) shouldBe 2
  }

  test("getOrThrow gives the value or throws an AlpacaException with the errors") {
    success.getOrThrow shouldBe 1
    val exception = intercept[AlpacaException](failure.getOrThrow)
    exception.errors shouldBe List(MyError(1), MyError(2))
    exception.getMessage shouldBe "error 1\nerror 2"
  }

  test("getOrThrow gives a parse's value, or throws its errors as an AlpacaException") {
    val SumLexer = lexer:
      case "\\+" => Token["+"]
      case number @ "[0-9]+" => Token["Num"](number.toInt)

    object SumParser extends Parser:
      val root: Rule[Int] = rule:
        case (SumLexer.Num(left), SumLexer.`+`(_), SumLexer.Num(right)) => left.value + right.value

    SumParser.parse(SumLexer.tokenize("1+2").getOrThrow).getOrThrow shouldBe 3

    SumParser.parse(SumLexer.tokenize("1+").getOrThrow) match
      case failure @ Result.Failure(_, _, errors) =>
        val exception = intercept[AlpacaException](failure.getOrThrow)
        exception.errors shouldBe errors
        exception.getMessage shouldBe errors.head.message
      case Result.Success(_, _) => fail("expected a failure")
  }
