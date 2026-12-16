package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import scala.annotation.unused

/**
 * The base of every lexer context: the state a lexer carries from one token to the next, read and assigned as `ctx`
 * in rule bodies, and snapshotted into every lexeme and [[LexerError]].
 *
 * A context must be a case class whose fields all have default values, since the `lexer` macro builds the initial
 * context from those defaults:
 * {{{
 * case class BrainLexContext(squareBrackets: Int = 0, line: Line = Line.Start) extends LexerCtx
 * }}}
 * A field whose type has a `given` [[Tracking]], like [[Line]] or [[Column]], is updated after every match.
 */
trait LexerCtx extends Product, Selectable:
  // inline, unlike a parser context's: `lexer` and `ErrorHandling.forLexer` rewrite an assignment while it is typed,
  // before this is inlined into the error, so an assignment anywhere else is reported then
  /** Not meant to be called: assigning a context field outside a lexer rule or handler is a compile error. */
  inline def applyDynamic(@unused inline name: String)(@unused inline args: Any*): Any =
    compiletime.error("Lexer context fields can only be assigned inside a lexer rule or an error handler")

object LexerCtx:

  /**
   * A lexer context with no fields, so lexemes and errors carry no position. Use it when you need neither line nor
   * column tracking.
   */
  final case class Empty() extends LexerCtx

  /**
   * The context of a `lexer` block without a type parameter: the [[Column]] and [[Line]] tracking fields, updated
   * after every match. Read them as plain `Int`s (`ctx.line`, `ctx.column`).
   *
   * In the context they are the position after the last match; in a lexeme they
   * are the position where its token starts.
   *
   * @param column the current column within the line (1-based, in code points)
   * @param line   the current line number (1-based)
   */
  final case class Default(
    column: Column = Column.Start,
    line: Line = Line.Start,
  ) extends LexerCtx
