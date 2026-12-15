package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.raise.*
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

final class ResultRaiseTest extends AnyFunSuite with Matchers:

  private val success: Result[Unit, Int, String] = Result.Success((), 1)
  private val failure: Result[Unit, Int, String] = Result.Failure((), Some(2), ::("boom", Nil))

  test("!! gives the value of a success") {
    either[::[String], Int](success.!!) shouldBe Right(1)
  }

  test("!! raises the errors of a failure, dropping a recovered value") {
    either[::[String], Int](failure.!!) shouldBe Left(::("boom", Nil))
  }
