package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.alpaca.internal.*
import halotukozak.alpaca.internal.lexer.Token

import scala.annotation.{compileTimeOnly, unused}

// Compile-time only: coverage cannot see it run.
// $COVERAGE-OFF$

// In its own file because an opaque type is transparent to the whole file that declares it.
/**
 * A reference to one of the parser's productions inside [[Resolutions]], taken from `production.<name>` or
 * `Production(symbols*)` and passed to `before`/`after`. It exists only at compile time, so it has no members and no
 * other way to create one.
 */
opaque type Production = Null

object Production:

  extension (@unused first: Production) {

    /**
     * Resolves the conflicts between this production or token and each of `others` in favour of `others`: the
     * reverse of [[before]]. `production.plus.after(CalcLexer.TIMES)` shifts `*` instead of reducing `plus`, so `*`
     * binds tighter than `+`.
     *
     * This is compile-time only and can be used only inside [[Resolutions]].
     *
     * @param others the productions and tokens that win over this one
     * @return a conflict resolution rule
     */
    @compileTimeOnly("`after` can only be used inside Resolutions(...)")
    infix def after[ParserType <: parser.Parser[?]: ResolutionScope](
      @unused others: (Production | Token[?, ?, ?])*,
    ): ConflictResolution =
      null.asInstanceOf[ConflictResolution]

    /**
     * Resolves the conflicts between this production or token and each of `others` in favour of this one: a production
     * is reduced rather than shifting a token of `others` or reducing a production of `others`; a token is shifted
     * rather than reducing a production of `others`. `production.plus.before(CalcLexer.PLUS)` reduces `1 + 2` before
     * shifting the next `+`, so `+` is left-associative.
     *
     * This is compile-time only and can be used only inside [[Resolutions]].
     *
     * @param others the productions and tokens this one wins over
     * @return a conflict resolution rule
     */
    @compileTimeOnly("`before` can only be used inside Resolutions(...)")
    infix def before[ParserType <: parser.Parser[?]: ResolutionScope](
      @unused others: (Production | Token[?, ?, ?])*,
    ): ConflictResolution =
      null.asInstanceOf[ConflictResolution]
  }

  /**
   * Creates a production reference from symbols.
   *
   * This is compile-time only and can be used only inside [[Resolutions]], to refer to a production by its
   * right-hand side, e.g. `Production(CalcParser.Expr, CalcLexer.MINUS, CalcParser.Expr)`.
   *
   * @param symbols the symbols on the right-hand side of the production
   * @return a production reference
   */
  @compileTimeOnly("`Production(...)` can only be used inside Resolutions(...)")
  def apply[ParserType <: parser.Parser[?]: ResolutionScope](@unused symbols: (Rule[?] | Token[?, ?, ?])*): Production =
    null
