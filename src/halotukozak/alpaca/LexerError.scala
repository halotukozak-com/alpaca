package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking
import alpaca.internal.*
import alpaca.internal.lexer.{contextField, LexerInput}

import scala.NamedTuple.AnyNamedTuple

/**
 * Input that did not match any token, as reported by `tokenize` in a [[Result.Failure]].
 *
 * Like a [[Lexeme]], it carries the lexer context's fields as they were where the input starts, read by name
 * (`error.line` when the context has a `line` field) on the errors `tokenize` returns.
 *
 * @param unexpected the input that was not matched: one character, or with `ErrorHandling.Strategy.SkipToNextMatch`
 *                   everything skipped up to the next match
 */
final class LexerError private[alpaca] (
  val unexpected: String,
  private[alpaca] val fieldNames: Array[String]^{},
  private[alpaca] val fieldValues: Array[Any]^{},
) extends Selectable,
    caps.Pure:
  /** The lexer context's fields, which the error carries; a lexer's own errors have them as `MyLexer.LexerError`. */
  type Fields <: AnyNamedTuple

  /** Backs context field selection by name (`error.NAME`); not meant to be called directly. */
  def selectDynamic(name: String): Any = contextField(fieldNames, fieldValues, name)

  /** A readable description, e.g. `Unexpected character '@'`. */
  def message: String = {
    val text = Printable(unexpected)
    if unexpected.codePointCount(0, unexpected.length) == 1 then show"Unexpected character '$text'"
    else show"""Unexpected input "$text""""
  }

  override def equals(that: Any): Boolean = that match
    case that: LexerError =>
      unexpected == that.unexpected && fieldNames.sameElements(that.fieldNames) &&
      fieldValues.sameElements(that.fieldValues)
    case _ => false

  override def hashCode: Int = (unexpected, fieldNames.toSeq, fieldValues.toSeq).##

  override def toString: String =
    (unexpected +: fieldNames.indices.map(i => s"${fieldNames(i)} = ${String.valueOf(fieldValues(i))}"))
      .mkString("LexerError(", ", ", ")")

object LexerError:
  /** An error carrying the fields of the lexer context `Ctx`, as an [[ErrorHandling]] for `Ctx` is given it. */
  type Of[Ctx] = LexerError withFields NamedTuple.From[Ctx]

  extension [Ctx, Value](result: Result[Ctx, LexerError, Value])
    /** The value; throws the errors as a [[LexerException]] if any input did not match a token. */
    def getOrThrow: Value = result match
      case Result.Success(_, value) => value
      case Result.Failure(_, _, errors) => throw LexerException(errors)

  /** An error for `unexpected`, with `ctx`'s fields as they are before it. */
  private[alpaca] def apply[CtxFields <: AnyNamedTuple](unexpected: String, fieldNames: Array[String]^{}, ctx: LexerCtx)
    : LexerError withFields CtxFields =
    new LexerError(unexpected, fieldNames, caps.freeze(Array.better.tabulate(ctx.productArity)(ctx.productElement)))
      .asInstanceOf[LexerError withFields CtxFields]

/**
 * Input no rule matched, as an [[ErrorHandling.forLexer]] handler gets it: the error, and a look at what follows.
 *
 * It is a capability, so with capture checking it can't be kept after the handler returns, as the input moves on.
 *
 * @param error what `tokenize` reports for the input, unless the handler skips more than the one character
 */
// `input` is `@untrackedCaptures`: the instance is a capability itself, and a tracked `input` refines its type, which
//   does not type check under scoverage
// TODO: https://github.com/halotukozak-com/alpaca/issues/930
final class Unmatched[+E <: LexerError] private[alpaca] (
  val error: E,
  @caps.unsafe.untrackedCaptures input: LexerInput^{caps.any.rd},
) extends caps.ExclusiveCapability:
  /**
   * A copy of at most the next `n` characters of the input, fewer at its end. The first of them is the one no rule
   * matched. Nothing is consumed.
   *
   * @throws IllegalArgumentException if `n` is negative
   */
  def peekInput(n: Int): String =
    require(n >= 0, s"peekInput length must be non-negative, got $n")
    input.subSequence(0, math.min(n, input.length)).toString

object Unmatched:
  /** Unmatched input of a lexer whose context type is `Ctx`. */
  type Of[Ctx] = Unmatched[LexerError.Of[Ctx]]

/**
 * Thrown by `getOrThrow` on a lexer [[Result]] when some input did not match a token.
 *
 * @param errors the errors the lexer reported, in input order
 */
final class LexerException private[alpaca] (val errors: ::[LexerError])
  extends RuntimeException(errors.map(_.message).mkString("\n"))
