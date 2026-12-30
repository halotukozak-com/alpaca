package halotukozak
package alpaca
package internal
package parser

import org.scalatest.funsuite.AnyFunSuite

final class LALRAutomatonTest extends AnyFunSuite:
  private val s = NonTerminal(Printable("S"))
  private val a = Terminal(Printable("a"))
  private val b = Terminal(Printable("b"))

  // S' -> S ; S -> a S b | ε
  private val start = Production.NonEmpty(Symbol.Start, NEL(s))
  private val nested = Production.NonEmpty(s, NEL[Symbol.NonEmpty](a, s, b))
  private val empty = Production.Empty(s)
  private val productions = List(start, nested, empty)
  private val byLhs = productions.groupBy(_.lhs)

  test("LR0Automaton builds the states and transitions of a recursive grammar") {
    val automaton = LR0Automaton(byLhs)

    assert(automaton.states.length == 5)
    assert(automaton.kernels.head == List(Core(start)))
    assert(automaton.goto(0).keySet == Set[Symbol](s, a))
    val afterA = automaton.goto(0)(a)
    assert(automaton.goto(afterA)(a) == afterA)
  }

  test("Lookaheads propagate end of input and the closing terminal") {
    val automaton = LR0Automaton(byLhs)
    val lookaheads = Lookaheads(automaton, byLhs, FirstSet(productions))
    val afterA = automaton.goto(0)(a)

    assert(lookaheads(0)(Core(start)) == Set(Symbol.EOF))
    assert(lookaheads(afterA)(Core(nested, 1)) == Set(Symbol.EOF, b))
  }

  test("State closure carries the terminals that may follow") {
    val state = State.fromItem(State.empty, start.toItem(), byLhs, FirstSet(productions))

    assert(state == Set(start.toItem(), nested.toItem(), empty.toItem()))
  }

  test("Item moves along its production and shows its position") {
    val item = nested.toItem()

    assert(item.nextSymbol == a)
    assert(item.nextTerminals(FirstSet(productions)) == Set(a, b))
    assert(item.nextItem.nextItem.nextItem.isLastItem)
    assert(item.nextItem.show.toString.startsWith("S -> a•Sb"))
    assert(empty.toItem().show.toString.startsWith("S -> •"))
    assert(Core(nested, 1).show.toString == "S -> a•Sb")
    assert(Core(empty).show.toString.startsWith("S -> •"))
  }

  test("Item rejects positions and steps outside its production") {
    intercept[Throwable](Item(nested, 4, Symbol.EOF)): Unit
    intercept[Throwable](Item(empty, 1, Symbol.EOF)): Unit
    intercept[Throwable](empty.toItem().nextSymbol): Unit
    intercept[Throwable](empty.toItem().nextItem): Unit
    intercept[Throwable](empty.toItem().nextTerminals(FirstSet(productions))): Unit
    intercept[Throwable](Core(empty).nextSymbol): Unit
  }
