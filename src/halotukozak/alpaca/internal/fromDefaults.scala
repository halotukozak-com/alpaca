package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.{containsOnly, TypeRepr as TypeName}

import halotukozak.made.{Made, MadeElem, MadeFieldElem, NotExists}

import scala.annotation.publicInBinary
import scala.compiletime.constValue
import scala.quoted.*

/** The factory of `T` built from its fields' default values, for a macro to splice in. */
// $COVERAGE-OFF$
private[alpaca] def fromDefaults[T: Type](using Quotes, Diagnostics): Expr[() -> T] =
  import quotes.reflect.*
  Expr
    .summon[Made.Of[T]]
    .map(made => '{ deriveFromDefaults[T](using $made) })
    .getOrElse(
      errorAndAbort(
        show"${Printable(TypeRepr.of[T].typeSymbol.name)} should be a case class.",
        Position.ofMacroExpansion,
      ),
    )

@publicInBinary inline private def deriveFromDefaults[T: Made.Of as m]: () -> T = inline m match
  case m: Made.ProductOf[T] =>
    () => m.fromTuple(collectDefaults(constValue[m.Label], m.elems).asInstanceOf[m.ElemTypes])
  case _ =>
    compiletime.error("The context should be a case class, not " + TypeName[T])

inline private def collectDefaults(inline owner: String, elems: Tuple)(using elems.type containsOnly MadeFieldElem)
  : Tuple =
  inline elems match
    case EmptyTuple => EmptyTuple
    case _: (head *: tail) =>
      val head = elems.head.asInstanceOf[head & MadeFieldElem]
      // the type of the default, not its value: under a user's capture checking the inlined value loses its type
      // TODO: match the value again once https://github.com/scala/scala3/issues/27827 is fixed
      inline compiletime.erasedValue[head.Default] match
        case _: NotExists =>
          compiletime.error(
            "Field `" + constValue[MadeElem.ExtractLabel[head]] + "` of " + owner +
              " has no default value. Every field of a lexer or parser context needs one, so that the initial context can be built.",
          )
        case _ =>
          (head.default: Any) *: collectDefaults(owner, elems.tail.asInstanceOf[tail & Tuple.Tail[elems.type]])
// $COVERAGE-ON$
