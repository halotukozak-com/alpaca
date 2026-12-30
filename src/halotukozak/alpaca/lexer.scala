package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

import alpaca.internal.*
import alpaca.internal.lexer.{IgnoredToken as _, Token as _, *}

import scala.annotation.{compileTimeOnly, publicInBinary}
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

  // Compile-time only: coverage cannot see it run.
  // $COVERAGE-OFF$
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
  // $COVERAGE-ON$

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
 * Type alias for lexer rule definitions.
 *
 * A lexer definition is a partial function that maps string patterns
 * (as regex literals) to token definitions.
 *
 * @tparam Ctx the global context type
 */
type LexerDefinition[Ctx <: LexerCtx] = PartialFunction[String, Token[ValidName, Ctx, Any]]
