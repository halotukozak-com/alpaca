package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

import scala.annotation.implicitNotFound
import scala.compiletime.{constValueTuple, erasedValue, summonFrom}
import scala.annotation.publicInBinary
import scala.deriving.Mirror
import halotukozak.commons.{containsOnly, toArrayOf}

/**
 * A per-token update for a single lexer-context field (a "fragment" such as
 * [[Line]] or [[Column]]).
 *
 * [[Tracking.materialize]] applies one `Tracking` instance to each case field of
 * the context for which a `given Tracking[FieldType]` resolves at the `lexer`
 * call, threading the result through a functional `copy`; fields with none are
 * left untouched by the hook (they only change in rule bodies).
 *
 * Lookup is ordinary given resolution at the `lexer` call: a `given` in lexical
 * scope there wins, otherwise the one in the field type's companion is used.
 * So a `given Tracking[Int]` in scope tracks every `Int` field of that lexer's
 * context, and a local `given Tracking[Column]` replaces [[Column]]'s own for
 * that lexer only.
 *
 * This is how tracking composes without inheritance: define a distinct field
 * type (e.g. an opaque type) and a `given Tracking[YourType]` in its companion,
 * then use it as a context field. A distinct type also keeps the update to the
 * fields meant for it, where a given for a common type like `Int` would reach
 * every field of that type.
 *
 * An instance is a function of the raw text of the token just matched and the field's current value, which returns the
 * field's new value.
 *
 * @tparam Field the fragment field type
 */
@implicitNotFound("No Tracking instance for the context fragment ${Field}")
trait Tracking[Field] extends ((String, Field) -> Field)

object Tracking:

  // a named type, as `materialize` is inlined into the call site, where a `^` in its type fails without capture checking
  //   ("class retainsCap is marked @experimental") and crashes `-Xcheck-macros`; a type alias would be dealiased
  private[alpaca] trait OnTokenMatch[Ctx <: LexerCtx] extends caps.Pure:
    def apply(token: Token[?, Ctx, ?], ctx: Ctx, state: LexerState^): Ctx

  /**
   * Derives the hook run after every token match for a context type: one
   * [[Tracking]] update per case field for which a `given` resolves at the
   * `lexer` call (see [[Tracking]] for the lookup),
   * followed by the fixed step every context needs regardless of what it
   * tracks -- apply the rule body's context changes and record the lexeme in the [[LexerState]]
   * (see [[materializeImpl]]). Cursor advancement itself already happened
   * earlier, in `Lexer`, before this hook runs.
   */
  @publicInBinary inline private[alpaca] def materialize[Ctx <: LexerCtx: Mirror.ProductOf as m]
    : OnTokenMatch[Ctx] =
    materializeImpl[Ctx](
      fieldSteps[m.MirroredElemTypes](0),
      constValueTuple[m.MirroredElemLabels].toArrayOf[String](using compiletime.summonInline),
    )

  /**
   * One `(index, update)` pair per case field for which `summonFrom` finds a
   * `given Tracking` where `lexer` is called;
   * fields with none are skipped entirely, rather than carried along as a
   * no-op, so that [[Derived.apply]] can tell -- without inspecting the
   * context -- whether there is any field update to do at all.
   */
  inline private def fieldSteps[Elems <: Tuple](index: Int): List[(index: Int, update: Tracking[?])] =
    inline erasedValue[Elems] match
      case _: EmptyTuple => Nil
      case _: (h *: t) =>
        val rest = fieldSteps[t](index + 1)
        summonFrom:
          case tracking: Tracking[`h`] =>
            (index = index, update = tracking) :: rest
          case _ => rest

  /**
   * Named (not anonymous-per-inline-site) so [[materialize]] stays cheap to
   * inline. `materialize` is itself `inline`, so this gets constructed from
   * wherever `lexer` is ultimately called -- it can't be `private`/
   * `private[alpaca]` (unlike a plain member, `@publicInBinary` isn't allowed
   * on a class), so it's a plain, unqualified class instead; it's still
   * effectively internal since
   * `internal.lexer` is never exported wholesale, only specific symbols are.
   *
   * All tracked fields are updated in a single snapshot of the context's
   * fields and rebuilt with one `Mirror.fromProduct` -- one allocation and one
   * reflective reconstruction per token match, regardless of how many fields
   * are tracked, rather than one per field. Contexts with no tracked fields
   * (`steps.isEmpty`) skip the snapshot/rebuild entirely. The updates are
   * indexed by field once, so a match builds each snapshot in a single pass
   * without allocating closures.
   *
   * A lexeme keeps the pre-match value of every tracked field, so it describes its token's start.
   */
  @publicInBinary private[Tracking] def materializeImpl[Ctx <: LexerCtx: Mirror.ProductOf as m](
    steps: List[(index: Int, update: Tracking[?])],
    fieldNames: Array[String],
  ): OnTokenMatch[Ctx] = {
    // the returned function is pure, so it keeps frozen arrays only; a lexeme holds `names` for the same reason
    val names = caps.freeze(Array.better.tabulate(fieldNames.length)(fieldNames(_)))
    // the update of each field, `null` for a field that isn't tracked
    val built: Array[Tracking[Any] | Null]^ = new Array[Tracking[Any] | Null](names.length)
    steps.foreach(step => built(step.index) = step.update.asInstanceOf[Tracking[Any]])
    val updates = caps.freeze(built)

    (token, ctx, state) => {
      val raw = state.lastRawMatched
      val afterFields =
        if steps.isEmpty then ctx
        else
          val values = Array.better.tabulate(names.length): index =>
            val update = updates(index)
            if update == null then ctx.productElement(index) else update(raw, ctx.productElement(index))
          m.fromProduct(Tuple.fromArray(values))

      token match {
        case DefinedToken(info, modifyCtx, remapping) =>
          val modified = modifyCtx(afterFields, raw)
          // tracked fields keep their pre-match values, so the lexeme describes its token's start
          // frozen as it is built: under scoverage `caps.freeze` doesn't type check on a named array
          val values = caps.freeze(Array.better.tabulate(names.length): index =>
            (if updates(index) == null then modified else ctx).productElement(index))
          val name = info.name.raw
          state.lastLexeme = Lexeme(
            name = name,
            value = remapping(modified, raw),
            text = raw,
            fieldNames = names,
            fieldValues = values,
          )
          modified

        case IgnoredToken(_, modifyCtx) =>
          modifyCtx(afterFields, raw)
      }
    }
  }
