package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

/**
 * A context fragment that tracks the current 1-based column within the line,
 * counted in Unicode code points (an emoji is one column), restarting after
 * every `\n`.
 *
 * Use it as a field of a lexer context:
 * {{{
 * case class MyCtx(column: Column = Column.Start) extends LexerCtx
 * }}}
 *
 * The lexer updates it after every match with the `given Tracking[Column]`
 * below, so the field can stay an immutable `val`. `Column <: Int`, so
 * `ctx.column` reads as a plain `Int` everywhere; a rule body can also assign it
 * (`ctx.column = Column(...)`).
 *
 * In a lexeme it is the column the token starts at, in a [[LexerError]] the
 * column the unmatched input starts at.
 */
// Named `Column`, not `Position`, to avoid shadowing the unrelated source `Position` type used throughout this
// library's own error reporting.
opaque type Column <: Int = Int

object Column:
  /** The column a fresh context starts on. */
  val Start: Column = 1

  /** The column `n`, e.g. to assign in a rule body: `ctx.column = Column(1)`. */
  def apply(n: Int): Column = n

  /**
   * After a match containing a `\n`: 1 plus the code points after its last `\n`. Otherwise advances by the number of
   * code points matched.
   */
  given Tracking[Column] = (matched, column) =>
    matched.lastIndexOf('\n') match
      case -1 => column + matched.codePointCount(0, matched.length)
      case lastNewline => 1 + matched.codePointCount(lastNewline + 1, matched.length)
