package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.raise.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

final class ResultUnliftTest extends AnyFunSuite with Matchers:

  private final case class Boom(text: String) extends AlpacaError:
    def message: String = text

  private val errors = ::(Boom("boom"), Nil)
  private val success: Result[Unit, Boom, Int] = Result.Success((), 1)
  private val failure: Result[Unit, Boom, Int] = Result.Failure((), None, errors)
  private val recovered: Result[Unit, Boom, Int] = Result.Failure((), Some(2), errors)

  test("!! gives the value of a success") {
    either[::[Boom], Int](success.!!) shouldBe Right(1)
  }

  test("!! raises the errors of a failure") {
    either[::[Boom], Int](failure.!!) shouldBe Left(errors)
  }

  test("!! raises the errors of a recovered failure, dropping its value") {
    either[::[Boom], Int](recovered.!!) shouldBe Left(errors)
  }

  test("accumulating goes on with the value of a recovered failure and notes its errors") {
    accumulating[::[Boom], Int](recovered.!! + 1) shouldBe Ior.Both(errors, 3)
  }

  test("accumulating raises for a failure that has no value") {
    accumulating[::[Boom], Int](failure.!!) shouldBe Ior.Left(errors)
  }

  test("accumulating combines the errors of every stage") {
    accumulating[::[Boom], Int](recovered.!! + recovered.!!) shouldBe Ior.Both(::(Boom("boom"), List(Boom("boom"))), 4)
  }
