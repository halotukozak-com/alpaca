package halotukozak
package alpaca
package internal
package parser

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.alpaca.internal.{AlgorithmError, DebugSettings, Showable}

import scala.annotation.tailrec

/**
 * Represents an LR(1) item in the parser's state machine.
 *
 * An item consists of a production with a position marker (the "dot")
 * indicating how much of the production has been recognized, plus a
 * lookahead terminal. For example: `E -> E • + T, $` means we have
 * recognized `E` and expect `+` next, with `$` as the lookahead.
 *
 * @param production  the grammar production
 * @param dotPosition the position of the dot (0 to production.rhs.size)
 * @param lookAhead   the lookahead terminal
 */
private[parser] final case class Item(
  production: Production,
  dotPosition: Int,
  lookAhead: Terminal,
)(using DebugSettings,
):
  production match
    case Production.NonEmpty(_, rhs, name) =>
      if dotPosition < 0 || rhs.sizeIs < dotPosition then
        throw AlgorithmError(show"dotPosition $dotPosition out of bounds for production $production")
    case _: Production.Empty =>
      if dotPosition != 0 then throw AlgorithmError(show"dotPosition for empty production must be 0, got $dotPosition")

  override val hashCode: Int = (production.hashCode, dotPosition, lookAhead).hashCode()

  /**
   * The symbol immediately after the dot.
   *
   * Callers must guard with `!isLastItem`; on the last item this throws (the exact exception
   * depends on the production kind, not part of this method's contract).
   */
  def nextSymbol: Symbol = production match
    case Production.NonEmpty(_, rhs, name) => rhs(dotPosition)
    case _: Production.Empty => throw AlgorithmError(show"$this is the last item, has no next symbol")

  /**
   * The item with the dot advanced by one position.
   *
   * @throws AlgorithmError if this is already the last item
   */
  def nextItem: Item =
    if isLastItem then throw AlgorithmError(show"$this already is the last item, cannot create any next one")
    else Item(production, dotPosition + 1, lookAhead)

  /** Whether the dot is at the end of the production. */
  val isLastItem: Boolean = production match
    case Production.NonEmpty(_, rhs, name) => rhs.sizeIs == dotPosition
    case _: Production.Empty => true

  /**
   * Computes the set of possible next terminals for this item: FIRST of the symbols after the next one, followed by the
   * lookahead. Never contains [[Symbol.Empty]].
   *
   * @param firstSet the FIRST set calculator
   * @return the set of terminals that could appear next
   */
  def nextTerminals(firstSet: FirstSet): Set[Terminal] = production match
    case Production.NonEmpty(lhs, rhs, name) =>
      @tailrec def loop(index: Int, acc: Set[Terminal]): Set[Terminal] =
        if index >= rhs.size then acc + lookAhead
        else
          val first = firstSet.first(rhs(index))
          if first.contains(Symbol.Empty) then loop(index + 1, acc ++ (first - Symbol.Empty)) else acc ++ first
      loop(dotPosition + 1, Set.empty)
    case _: Production.Empty => throw AlgorithmError(show"$this is an empty production, has no next terminals")

private[parser] object Item:
  given Showable[Item] =
    case Item(Production.NonEmpty(lhs, rhs, name), dotPosition, lookAhead) =>
      val (left, right) = rhs.splitAt(dotPosition)
      show"$lhs -> ${left.mkShow}•${right.mkShow}, $lookAhead"
    case Item(Production.Empty(lhs, name), _, lookAhead) =>
      show"$lhs -> •${Symbol.Empty}, $lookAhead"
