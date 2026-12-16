package halotukozak
package alpaca

import language.experimental.captureChecking

// separation checking is off here: `private var lastLexeme` is a mutable variable in a class that does not extend
//   `Stateful` or `Mutable`
//   https://github.com/halotukozak-com/alpaca/issues/873

import alpaca.internal.*
import alpaca.internal.lexer.{IgnoredToken as _, Token as _, *}

import scala.NamedTuple.AnyNamedTuple
import scala.annotation.{compileTimeOnly, publicInBinary, unused}
import scala.quoted.*

/**
 * Public re-exports of lexer types users are expected to reference directly
 *  (lexer and lexeme types, custom `given` instances, tracking traits, large-file tokenization) even
 *  though they are implemented under `internal.lexer`.
 */
export alpaca.internal.lexer.{Column, LazyReader, Lexeme, Lexer, Line, Tracking}

/**
 * Creates a lexer from a DSL-based definition.
 *
 * This is the main entry point for defining a lexer. It uses a macro to
 * compile the lexer definition into efficient tokenization code.
 *
 * Example:
 * {{{
 * val myLexer = lexer {
 *   case "\\d+" => Token["number"]
 *   case "[a-zA-Z]+" => Token["identifier"]
 *   case "\\s+" => Token.Ignored
 * }
 * }}}
 *
 * @tparam Ctx the global context type, defaults to [[LexerCtx.Default]]
 * @param rules the lexer rules as a partial function
 * @param errorHandling implicit ErrorHandling for custom error recovery
 * @return a [[Lexer]] that can tokenize input strings
 */
transparent inline def lexer[Ctx <: LexerCtx](
  using Ctx withDefault LexerCtx.Default,
)(
  inline rules: LexerScope.Of[Ctx] ?-> LexerDefinition[Ctx],
)(using errorHandling: ErrorHandling[Ctx],
): Lexer[Ctx] =
  ${ createLexerImpl[Ctx]('{ rules }, '{ errorHandling }) }

/**
 * What `Token["NAME"]` and `Token["NAME"](value)` return inside a `lexer` block: a marker the `lexer` macro reads to
 * define a token. It exists only at compile time and cannot be created or extended outside the library.
 *
 * The token a lexer defines is read as `MyLexer.NAME`, and its type is named the same way: `val t: MyLexer.NAME =
 * MyLexer.NAME`. In a parser, `MyLexer.NAME(lexeme)` matches one; as a type, a token can be a `SeparatedBy` separator,
 * and in `Resolutions(...)` it can be ordered against productions.
 *
 * @tparam Name  the token's name
 * @tparam Ctx   the lexer context type
 * @tparam Value the type of the value its lexemes carry
 */
sealed class Token[+Name <: ValidName, +Ctx <: LexerCtx, +Value] private[alpaca] ()

/**
 * What `Token.Ignored` returns inside a `lexer` block: its matches are consumed but produce no lexeme. Use it for
 * whitespace, comments and anything else the parser should not see.
 *
 * @tparam Ctx the lexer context type
 */
final class IgnoredToken[+Ctx <: LexerCtx] private[alpaca] () extends Token[ValidName, Ctx, Nothing]

/** Factory methods for creating token definitions in the lexer DSL. */
object Token:

  /**
   * Creates an ignored token that will be matched but not included in the output.
   *
   * This is compile-time only and should only be used inside lexer definitions.
   *
   * @return a token that will be ignored
   */
  @compileTimeOnly("Should never be called outside the lexer definition")
  def Ignored(using s: LexerScope): IgnoredToken[s.Ctx] = new IgnoredToken

  /**
   * Creates a token whose lexemes carry no value (`()`). To carry the matched text or anything computed from it, bind
   * the match and pass it: `case n @ "[0-9]+" => Token["NUM"](n.toInt)`.
   *
   * This is compile-time only and should only be used inside lexer definitions.
   *
   * @tparam Name the token name
   * @return a token definition
   */
  @compileTimeOnly("Should never be called outside the lexer definition")
  def apply[Name <: ValidName](using s: LexerScope): Token[Name, s.Ctx, Unit] =
    new Token[Name, s.Ctx, Unit]

  /**
   * Creates a token whose lexemes carry `value`, typically computed from the bound match.
   *
   * This is compile-time only and should only be used inside lexer definitions.
   *
   * @tparam Name the token name
   * @param value the value its lexemes carry
   * @return a token definition
   */
  @compileTimeOnly("Should never be called outside the lexer definition")
  def apply[Name <: ValidName](value: Any)(using s: LexerScope): Token[Name, s.Ctx, value.type] =
    new Token[Name, s.Ctx, value.type]

// The returned type is the concrete context type `C` refined with a getter
// and a setter for every case field that doesn't already have a real setter,
// e.g. for `case class Ctx(count: Int)`: `C { def count: Int; def count_=(v:
// Int): Unit }`. This is what lets `ctx.count += 1` type-check even when
// `count` is an immutable `val` — the real getter always wins over the
// structural one, but the structural setter is used since there is no real
// one. The `lexer` macro then rewrites every such structural assignment back
// into a `copy` (see `rewriteCtxMutations`) before the rule is compiled, so
// the structural setter is never actually invoked at runtime for a `case
// class` context: this type exists purely to make the mutation-looking
// syntax type-check. Contexts that still declare `var` fields are
// unaffected: the real `var` setter shadows the structural one and the
// assignment mutates in place, exactly as before, and in fact never gains a
// refinement member in the first place.
//
// `Ctx` is inferred as a fresh, unbound type parameter from whatever context
// function currently binds the `LexerScope` — deliberately *not* `scope.ctx.type`: refining the
// singleton type of the specific enclosing lambda parameter, rather than the
// nominal class `Ctx`, is what a `lexer` rule's own macro (which tears the
// rule apart and rebuilds its pieces as fresh lambdas — see `createLexer.scala`)
// empirically stumbles on downstream, even though the two only differ in
// which stable path they're attached to.
/**
 * The context inside a `lexer` rule body or an [[ErrorHandling.forLexer]] handler: read its fields, or assign them
 * (`ctx.count += 1`) to change the context for the tokens that follow. The assignment is rewritten into a `copy`, so
 * the fields can stay `val`s.
 *
 * In a parser action or an [[ErrorHandling.forParser]] handler it is the parser context, the same way.
 */
transparent inline def ctx[Ctx <: AlpacaCtx: CtxScope.Of as scope]: Ctx = ${ ctxImpl[Ctx]('scope) }

// $COVERAGE-OFF$
@publicInBinary private[alpaca] def ctxImpl[C <: AlpacaCtx: Type](scope: Expr[CtxScope.Of[C]])(using Quotes)
  : Expr[C] = {
  import quotes.reflect.*

  val ctxTpe = TypeRepr.of[C].widen

  val fields = ctxTpe.typeSymbol.caseFields.iterator
    .filterNot(_.flags.is(Flags.Mutable))
    .map(f => (f.name, ctxTpe.memberType(f)))

  val refined = fields.foldLeft(TypeRepr.of[C]):
    case (acc, (name, tpe)) =>
      val withGetter = Refinement(acc, name, tpe)
      Refinement(withGetter, s"${name}_=", MethodType(List("v"))(_ => List(tpe), _ => TypeRepr.of[Unit]))

  refined.asType match
    case '[type r <: C; r] => '{ CtxScope.ctx($scope).asInstanceOf[r] }
}

// $COVERAGE-ON$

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
  // Engine state. `private`, not `private[alpaca]`: private members aren't inherited, so a user context may have
  // fields with the same names. The library reads and writes them through the `engine*` extensions in the companion.
  private var lastLexeme: Lexeme[?, ?] | Null = compiletime.uninitialized
  private var lastRawMatched: String = compiletime.uninitialized
  private var input: CharSequence = compiletime.uninitialized

  /**
   * Propagates the engine-internal bookkeeping fields above from `prev` onto
   * `this`, e.g. after a `copy()` produced a fresh instance for an immutable
   * context field update. Used by macro-generated code (see `ctx` in
   * `lexer.scala` and [[alpaca.internal.lexer.Tracking.materialize]]); user code
   * never needs to call this.
   *
   * @note This is for internal use only and should not be called directly.
   */
  @publicInBinary
  private[alpaca] def carryEngineStateFrom(prev: LexerCtx): this.type =
    input = prev.input
    lastRawMatched = prev.lastRawMatched
    lastLexeme = prev.lastLexeme
    this

  // inline, unlike a parser context's: `lexer` and `ErrorHandling.forLexer` rewrite an assignment while it is typed,
  // before this is inlined into the error, so an assignment anywhere else is reported then
  /** Not meant to be called: assigning a context field outside a lexer rule or handler is a compile error. */
  inline def applyDynamic(@unused inline name: String)(@unused inline args: Any*): Any =
    compiletime.error("Lexer context fields can only be assigned inside a lexer rule or an error handler")

object LexerCtx:

  extension (ctx: LexerCtx) {

    /** The input still to be tokenized. */
    @publicInBinary private[alpaca] def input: CharSequence = ctx.input
    @publicInBinary private[alpaca] def input_=(remaining: CharSequence): Unit = ctx.input = remaining

    /** The raw string the last token matched. */
    @publicInBinary private[alpaca] def lastRawMatched: String = ctx.lastRawMatched
    @publicInBinary private[alpaca] def lastRawMatched_=(matched: String): Unit = ctx.lastRawMatched = matched

    /** The last lexeme created. */
    @publicInBinary private[alpaca] def lastLexeme: Lexeme[?, ?] | Null = ctx.lastLexeme
    @publicInBinary private[alpaca] def lastLexeme_=(lexeme: Lexeme[?, ?] | Null): Unit = ctx.lastLexeme = lexeme
  }

  /** Default error handler for any [[LexerCtx]]: stop at the first unrecognised character and report it. */
  given [Ctx <: LexerCtx] => ErrorHandling[Ctx] = ErrorHandling.stopping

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

/**
 * Input that did not match any token, as reported by `tokenize` in a [[Result.Failure]].
 *
 * Like a [[Lexeme]], it carries the lexer context's fields as they were where the input starts, read by name
 * (`error.line` when the context has a `line` field) on the errors `tokenize` returns.
 *
 * @param unexpected the input that was not matched: one character, or with `ErrorHandling.Strategy.SkipToNextMatch`
 *                   everything skipped up to the next match
 */
sealed class LexerError private[alpaca] (
  val unexpected: String,
  private[alpaca] val fieldNames: Array[String]^{},
  private[alpaca] val fieldValues: Array[Any]^{},
) extends Selectable,
    caps.Pure:
  /** The lexer context's fields, which the error carries; a lexer's own errors have them as `MyLexer.LexerError`. */
  type Fields <: AnyNamedTuple

  /** Backs context field selection by name (`error.NAME`); not meant to be called directly. */
  final def selectDynamic(name: String): Any = contextField(fieldNames, fieldValues, name)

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
    (unexpected +: fieldNames.lazyZip(fieldValues).map((name, value) => s"$name = ${String.valueOf(value)}"))
      .mkString("LexerError(", ", ", ")")

object LexerError:
  /**
   * The error as an [[ErrorHandling]] handler gets it, while the input is still there to look at. The errors `tokenize`
   * returns are plain [[LexerError]]s.
   */
  final class Unhandled private[alpaca] (
    unexpected: String,
    fieldNames: Array[String]^{},
    fieldValues: Array[Any]^{},
    private var input: CharSequence | Null,
  ) extends LexerError(unexpected, fieldNames, fieldValues):

    /**
     * A copy of at most the next `n` characters of the input, starting with the unexpected one, fewer at its end.
     *
     * @throws IllegalArgumentException if `n` is negative
     * @throws IllegalStateException if called after the handler returned
     */
    def peek(n: Int): String =
      require(n >= 0, s"peek length must be non-negative, got $n")
      val rest = input
      if rest == null then throw IllegalStateException("peek can only be called inside the error handler")
      rest.subSequence(0, math.min(n, rest.length)).toString

    private[alpaca] def handled(): LexerError =
      input = null
      new LexerError(this.unexpected, this.fieldNames, this.fieldValues)

  /** An error carrying the fields of the lexer context `Ctx`, as an [[ErrorHandling]] for `Ctx` is given it. */
  type Of[Ctx] = LexerError withFields NamedTuple.From[Ctx]

  extension [Ctx, Value](result: Result[Ctx, LexerError, Value])
    /** The value; throws the errors as a [[LexerException]] if any input did not match a token. */
    def getOrThrow: Value = result match
      case Result.Success(_, value) => value
      case Result.Failure(_, _, errors) => throw LexerException(errors)

  object Unhandled:
    /** An unhandled error carrying the fields of the lexer context `Ctx`. */
    type Of[Ctx] = Unhandled withFields NamedTuple.From[Ctx]

  private[alpaca] def unhandled(unexpected: String, fieldNames: Array[String], ctx: LexerCtx, input: CharSequence)
    : Unhandled =
    new Unhandled(unexpected, fieldNames, Array.better.tabulate(ctx.productArity)(ctx.productElement), input)

  /** An error for `unexpected`, with `ctx`'s fields as they are before it. */
  private[alpaca] def apply[CtxFields <: AnyNamedTuple](unexpected: String, fieldNames: Array[String], ctx: LexerCtx)
    : LexerError withFields CtxFields =
    new LexerError(unexpected, fieldNames, Array.better.tabulate(ctx.productArity)(ctx.productElement))
      .asInstanceOf[LexerError withFields CtxFields]

/**
 * Thrown by `getOrThrow` on a lexer [[Result]] when some input did not match a token.
 *
 * @param errors the errors the lexer reported, in input order
 */
final class LexerException private[alpaca] (val errors: ::[LexerError])
  extends RuntimeException(errors.map(_.message).mkString("\n"))

/**
 * Type alias for lexer rule definitions.
 *
 * A lexer definition is a partial function that maps string patterns
 * (as regex literals) to token definitions.
 *
 * @tparam Ctx the global context type
 */
type LexerDefinition[Ctx <: LexerCtx] = PartialFunction[String, Token[ValidName, Ctx, Any]]
