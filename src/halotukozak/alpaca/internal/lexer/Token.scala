package halotukozak
package alpaca
package internal
package lexer

// capture checking is off here: `MCodec` derivation produces a type the capture checker rejects

import halotukozak.alpaca.internal.{Printable, Showable, ValidName}
import halotukozak.alpaca.{LexerCtx, SepValue}
import halotukozak.mcodec.MCodec
import halotukozak.regex.{Regex, RegexParseError, RegexParser, TokenMatcher}

import java.util.concurrent.atomic.AtomicInteger
import scala.annotation.unchecked.uncheckedVariance as uv
import scala.annotation.{publicInBinary, unused}
import scala.quoted.*

/**
 * Type alias for context manipulation functions.
 *
 * These functions are used to update the lexer context as tokens are matched.
 * The updated context is returned rather than mutated in place, so that user
 * contexts can be immutable `case class`es: the `lexer` macro rewrites every
 * `ctx.field = ...` / `ctx.field += ...` inside a rule into a `copy` and threads
 * the result through here. Contexts that still declare `var` fields keep working
 * unchanged (the assignment mutates in place and the same instance is returned).
 *
 * @tparam Ctx the global context type
 */
private[lexer] type CtxManipulation[Ctx <: LexerCtx] = Ctx => Ctx

/**
 * Information about a token definition.
 *
 * Contains the token's name, pattern, a unique group name for regex matching, and whether
 * matches are dropped from the lexeme stream.
 *
 * @param name the token name
 * @param regexGroupName a unique name for the regex capture group
 * @param pattern the regex pattern that matches this token
 * @param ignored whether matches of this token are dropped from the lexeme stream
 */
private[lexer] final case class TokenInfo(
  name: Printable,
  regexGroupName: String,
  pattern: Printable,
  ignored: Boolean,
) derives ToExprFactory

private[lexer] object TokenInfo:
  private val counter = AtomicInteger(0)

  /**
   * Generates a unique name for a regex capture group.
   *
   * @return a unique token group name
   */
  private[lexer] def nextRegexGroupName(): String = s"token${counter.getAndIncrement()}"

  given Showable[TokenInfo] = Showable.fromToString

  // Excludes regexGroupName, an internal-only detail with no meaning to the export's consumer.
  given MCodec[(info: TokenInfo, source: Source)] =
    MCodec
      .derived[(name: Printable, pattern: Printable, ignored: Boolean, source: Source)]
      .transform(
        onWrite = { case (TokenInfo(name, _, pattern, ignored), source) =>
          (name = name, pattern = pattern, ignored = ignored, source = source)
        },
        onRead = _ => throw UnsupportedOperationException("TokenInfo's export codec is write-only"),
      )
// $COVERAGE-ON$
/**
 * Base trait for all token types.
 *
 * A token represents a lexical unit matched by the lexer. It contains information
 * about the token's name, pattern, and how to manipulate the lexer context when matched.
 *
 * @tparam Name the token name type
 * @tparam Ctx the global context type
 * @tparam Value the value type extracted from the matched text
 */
sealed trait Token[+Name <: ValidName, -Ctx <: LexerCtx, +Value]:

  /** Token information including name and pattern. */
  @publicInBinary
  private[alpaca] val info: TokenInfo

  /** Function to update the context when this token is matched. */
  private[lexer] val ctxManipulation: CtxManipulation[Ctx @uv]

private[alpaca] final case class DefinedToken[
  Name <: ValidName,
  -Ctx <: LexerCtx,
  +Value,
  +LexemeTpe <: Lexeme[Name, Value],
](
  @publicInBinary private[alpaca] info: TokenInfo,
  private[lexer] ctxManipulation: CtxManipulation[Ctx @uv],
  private[lexer] remapping: Ctx => Value,
) extends Token[Name, Ctx, Value]:

  inline def unapply(@unused x: Any)(using @unused scope: ProductionScope): Option[LexemeTpe] =
    null.asInstanceOf[Option[LexemeTpe]]
  inline def List(using @unused scope: ProductionScope): PartialFunction[Any, List[LexemeTpe]] =
    null.asInstanceOf[PartialFunction[Any, List[LexemeTpe]]]
  inline def Option(using @unused scope: ProductionScope): PartialFunction[Any, Option[LexemeTpe]] =
    null.asInstanceOf[PartialFunction[Any, Option[LexemeTpe]]]
  inline def SeparatedBy[Separator](using @unused scope: ProductionScope)
    : PartialFunction[Any, List[LexemeTpe | SepValue[Separator]]] =
    null.asInstanceOf[PartialFunction[Any, List[LexemeTpe | SepValue[Separator]]]]

/**
 * A token that is matched but not included in the output.
 *
 * Ignored tokens are useful for whitespace, comments, and other lexical
 * elements that should be recognized but not passed to the parser.
 *
 * @tparam Name the token name type
 * @tparam Ctx the global context type
 * @param info token information
 * @param ctxManipulation function to update context
 */
private[alpaca] final case class IgnoredToken[Name <: ValidName, -Ctx <: LexerCtx](
  @publicInBinary private[alpaca] info: TokenInfo,
  private[lexer] ctxManipulation: CtxManipulation[Ctx @uv],
) extends Token[Name, Ctx, Nothing]

private[alpaca] def RecoveredToken[Ctx <: LexerCtx](matched: String): IgnoredToken[matched.type, Ctx] =
  IgnoredToken(
    TokenInfo(Printable(matched), s"<unrecognized \"$matched\">", Printable(matched), ignored = true),
    unchangedCtx,
  )

// Function values shared by generated tokens, so the lexer macro doesn't emit the same lambda for every token.
private val identityFunction: Any => Any = identity

@publicInBinary private[alpaca] def unchangedCtx[Ctx <: LexerCtx]: CtxManipulation[Ctx] =
  identityFunction.asInstanceOf[CtxManipulation[Ctx]]
@publicInBinary private[alpaca] val discard: LexerCtx => Unit = _ => ()
@publicInBinary private[alpaca] val rawMatched: LexerCtx => String = _.lastRawMatched

@publicInBinary private[alpaca] object DefinedToken

@publicInBinary private[alpaca] object IgnoredToken
