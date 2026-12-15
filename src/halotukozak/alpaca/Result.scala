package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.Unlift
import java.util.NoSuchElementException

/**
 * The outcome of tokenizing or parsing: the value, or the errors met on the way.
 *
 * Both cases carry the context (lexer or parser) as it was when the run ended. A [[Result.Failure]] may still hold a
 * value in `recovered`, when an error-handling strategy skipped past the errors and the run went on to the end;
 * otherwise `recovered` is `None`.
 *
 * {{{
 * MyParser.parse(lexemes) match
 *   case Result.Success(ctx, value) => println(value)
 *   case Result.Failure(ctx, recovered, errors) => errors.foreach(e => println(e.message))
 * }}}
 *
 * For Alpaca's own error types, `getOrThrow` returns the value or throws the errors as an exception
 * ([[LexerException]] for [[LexerError]]s, [[ParserException]] for [[ParserError]]s).
 *
 * `Result` is an [[halotukozak.commons.Unlift]], so `!!` inside a `Raise` scope gives the value or raises the errors, and
 * inside `accumulating` a [[Result.Failure]] that has a recovered value notes the errors and goes on with it.
 *
 * @tparam Ctx   the lexer or parser context type
 * @tparam Err   the error type: [[LexerError]] for `tokenize`, [[ParserError]] for `parse`
 * @tparam Value the value: the lexemes for `tokenize`, the root rule's result for `parse`; last, as `Unlift` asks
 */
enum Result[+Ctx, +Err, +Value]:
  /** The context as it was when the run ended. */
  def ctx: Ctx

  /** The whole input was accepted and produced `value`. */
  case Success(ctx: Ctx, value: Value)

  /**
   * Some input was not accepted; `errors` says what and where, in input order. `recovered` is the value produced
   * anyway when an error-handling strategy skipped past the errors, `None` when the run stopped at the first one.
   * `errors` is never empty, and as a `::` it is a plain `List`.
   */
  case Failure(ctx: Ctx, recovered: Option[Value], errors: ::[Err])

  /** The value, or `None` if there were errors. */
  def toOption: Option[Value] = this match
    case Success(_, value) => Some(value)
    case Failure(_, _, _) => None

  /** The value on the right, or the errors on the left. */
  def toEither: Either[::[Err], Value] = this match
    case Success(_, value) => Right(value)
    case Failure(_, _, errors) => Left(errors)

object Result:
  given unlift: [Ctx, Err] => Unlift[[Value] =>> Result[Ctx, Err, Value]]:
    type Error = ::[Err]

    def hasValue[A](elem: Result[Ctx, Err, A]): Boolean = elem match
      case Success(_, _) => true
      case Failure(_, recovered, _) => recovered.isDefined

    def hasError[A](elem: Result[Ctx, Err, A]): Boolean = elem match
      case Success(_, _) => false
      case Failure(_, _, _) => true

    def value[A](elem: Result[Ctx, Err, A]): A = elem match
      case Success(_, value) => value
      case Failure(_, Some(value), _) => value
      case Failure(_, None, _) => throw NoSuchElementException("value on a Failure without a recovered value")

    def error[A](elem: Result[Ctx, Err, A]): ::[Err] = elem match
      case Failure(_, _, errors) => errors
      case Success(_, _) => throw NoSuchElementException("error on a Success")
