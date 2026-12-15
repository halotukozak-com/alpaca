package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.raise.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

final class ResultUnliftTest extends AnyFunSuite with Matchers:

  private val errors = ::("boom", Nil)
  private val success: Result[Unit, String, Int] = Result.Success((), 1)
  private val failure: Result[Unit, String, Int] = Result.Failure((), None, errors)
  private val recovered: Result[Unit, String, Int] = Result.Failure((), Some(2), errors)

  test("!! gives the value of a success") {
    either[::[String], Int](success.!!) shouldBe Right(1)
  }

  test("!! raises the errors of a failure") {
    either[::[String], Int](failure.!!) shouldBe Left(errors)
  }

  test("!! raises the errors of a recovered failure, dropping its value") {
    either[::[String], Int](recovered.!!) shouldBe Left(errors)
  }

  test("accumulating goes on with the value of a recovered failure and notes its errors") {
    accumulating[::[String], Int](recovered.!! + 1) shouldBe Ior.Both(errors, 3)
  }

  test("accumulating raises for a failure that has no value") {
    accumulating[::[String], Int](failure.!!) shouldBe Ior.Left(errors)
  }

  test("accumulating combines the errors of every stage") {
    accumulating[::[String], Int](recovered.!! + recovered.!!) shouldBe Ior.Both(::("boom", List("boom")), 4)
  }
