package halotukozak
package alpaca.internal.lexer

import halotukozak.alpaca.internal.lexer.OffsetCharSequence
import org.scalatest.funsuite.AnyFunSuite

final class OffsetCharSequenceTest extends AnyFunSuite:

  test("length returns correct value for fresh instance") {
    val ocs = OffsetCharSequence("hello")
    assert(ocs.length == 5)
  }

  test("length returns correct value after advancement") {
    val ocs = OffsetCharSequence("hello").from(2)
    assert(ocs.length == 3)
  }

  test("charAt returns correct character at position") {
    val ocs = OffsetCharSequence("abcdef")
    assert(ocs.charAt(0) == 'a')
    assert(ocs.charAt(3) == 'd')
    assert(ocs.charAt(5) == 'f')
  }

  test("charAt returns correct character after advancement") {
    val ocs = OffsetCharSequence("abcdef").from(3)
    assert(ocs.charAt(0) == 'd')
    assert(ocs.charAt(1) == 'e')
    assert(ocs.charAt(2) == 'f')
  }

  test("subSequence returns correct substring") {
    val ocs = OffsetCharSequence("abcdef")
    assert(ocs.subSequence(1, 4).toString == "bcd")
  }

  test("subSequence returns correct substring after advancement") {
    val ocs = OffsetCharSequence("abcdef").from(2)
    assert(ocs.subSequence(0, 3).toString == "cde")
    assert(ocs.subSequence(1, 2).toString == "d")
  }

  test("from returns an advanced view and leaves the original as it was") {
    val ocs = OffsetCharSequence("abcdef")
    val advanced = ocs.from(3)
    assert(advanced.toString == "def")
    assert(ocs.toString == "abcdef")
  }

  test("from called multiple times accumulates offset correctly") {
    val twice = OffsetCharSequence("abcdefgh").from(2)
    assert(twice.charAt(0) == 'c')
    assert(twice.length == 6)
    val thrice = twice.from(3)
    assert(thrice.charAt(0) == 'f')
    assert(thrice.length == 3)
  }

  test("toString returns visible portion after advancement") {
    val ocs = OffsetCharSequence("hello world").from(6)
    assert(ocs.toString == "world")
  }

  test("length equals zero after advancing past all content") {
    val ocs = OffsetCharSequence("abc").from(3)
    assert(ocs.length == 0)
  }

  test("CharSequence contract: charAt(0) after from(3) on 'abcdef' returns 'd'") {
    val ocs = OffsetCharSequence("abcdef").from(3)
    assert(ocs.charAt(0) == 'd')
  }
