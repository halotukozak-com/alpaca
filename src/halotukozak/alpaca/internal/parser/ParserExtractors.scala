package halotukozak
package alpaca
package internal
package parser

// capture checking is off here: `object ParserExtractors needs to extend Capability since it has fields with any in
//   their types`
//   https://github.com/halotukozak-com/alpaca/issues/870

import halotukozak.alpaca.internal.lexer.Token
import halotukozak.alpaca.internal.parser.ParserExtractors.*

import scala.quoted.*
import scala.reflect.NameTransformer

// $COVERAGE-OFF$

/**
 * Strips a `TypedOrTest` wrapper (a `: SomeType` type-test in a pattern) down to
 * the pattern underneath, used during macro expansion of parser rule definitions.
 */
private[parser] val skipTypedOrTest: (quotes: Quotes) ?=> PartialFunction[quotes.reflect.Tree, quotes.reflect.Tree] =
  import quotes.reflect.*
  {
    case TypedOrTest(inner, _) => inner
    case other => other
  }

/**
 * Matches a `val` or `def` definition with its right-hand side, which is only there when the definition's tree was
 * retained (`-Yretain-trees`).
 */
private[parser] val DefinitionRhs
  : (quotes: Quotes) ?=> PartialFunction[quotes.reflect.Tree, (String, quotes.reflect.Term)] =
  import quotes.reflect.*
  { case definition: ValOrDefDef if definition.rhs.isDefined => (definition.name, definition.rhs.get) }

/**
 * Matches a `rule(...)` call with its productions. Matched in reflect rather than with a quote pattern, which fails on
 * the productions' type: it depends on the parser's scope.
 */
private[internal] val RuleCall: (quotes: Quotes) ?=> PartialFunction[quotes.reflect.Term, List[quotes.reflect.Term]] = {
  import quotes.reflect.*
  val rule = Symbol.requiredMethod("halotukozak.alpaca.rule")

  {
    case Apply(TypeApply(Apply(fn, _ :: Nil), _), Typed(Repeated(productions, _), _) :: Nil) if fn.symbol == rule =>
      productions
  }
}

/** A production with where it is defined and the action it runs on reduction. */
private[parser] type ProductionWithAction[Ctx <: ParserCtx] = (
  production: Production,
  source: Source,
  action: Expr[Action[Ctx]],
)

/** A pattern's bound value and how the action sees it; generic in `B` since `Bind` is path-dependent on `Quotes`. */
private[parser] type Binding[B] = (bind: Option[B], adapt: Expr[Any] => Expr[Any])

/**
 * Analyzes a single pattern from a parser rule definition during macro expansion,
 * extracting the grammar symbol it matches (terminal or non-terminal) together
 * with any EBNF desugaring (`Option`, `List`, `SeparatedBy`) it requires.
 *
 * Gives `null` for a pattern of a known shape that is reported as invalid, so that its production is skipped.
 */
private[parser] def extractEBNFAndAction[Ctx <: ParserCtx: Type](using Quotes, Diagnostics): PartialFunction[
  quotes.reflect.Tree,
  (
    symbol: parser.Symbol.NonEmpty,
    binding: Binding[quotes.reflect.Bind],
    others: List[ProductionWithAction[Ctx]],
  ) | Null,
] = {
  import quotes.reflect.*

  def symbolFromType(separator: TypeTree): parser.Symbol.NonEmpty | Null = separator.tpe.dealias.widen.asType match
    case '[type name <: ValidName; Token[name, ?, ?]] => Terminal(Printable(ValidName.from[name]))
    case '[Rule[?]] => NonTerminal(Printable(NameTransformer.decode(separator.tpe.termSymbol.name)))
    case _ =>
      error(
        show"SeparatedBy separator must be a Token or Rule type, but got: ${separator.tpe.show.showRaw}",
        separator.pos,
      )

  type SymbolExtractor = PartialFunction[Tree, (name: String, bind: Option[Bind], extractor: String | Null)]

  enum Extractor[T: Type] extends SymbolExtractor:
    case Terminal extends Extractor[Token[?, ?, ?]]
    case NonTerminal extends Extractor[Rule[?]]

    private val underlying: SymbolExtractor =
      case skipTypedOrTest(
            Unapply(
              Select(Extractor.WithoutScope(Extractor.Unpack(term, name, extractor)), Names.Unapply),
              _,
              List(Extractor.Bind(bind)),
            ),
          ) if term.tpe <:< TypeRepr.of[T] =>
        (NameTransformer.decode(name), bind, extractor)
    override def isDefinedAt(x: Tree): Boolean = underlying.isDefinedAt(x)
    override def apply(x: Tree): (name: String, bind: Option[Bind], extractor: String | Null) = underlying.apply(x)

  object Extractor:
    // `.List`, `.Option` and `.SeparatedBy` take the `ProductionScope` as an argument
    val WithoutScope: PartialFunction[Tree, Tree] =
      case Apply(fn, List(scope)) if scope.tpe <:< TypeRepr.of[ProductionScope] => fn
      case other => other

    private val Name: PartialFunction[Term, String] =
      case Select(_, name) => name
      case Ident(name) => name
      case Literal(StringConstant(name)) => name
      case TypeApply(
            Select(Apply(Extractor.Name(Names.SelectDynamic), List(Extractor.Name(name))), Names.AsInstanceOf),
            List(_),
          ) =>
        name

    private val Unpack: PartialFunction[Tree, (qualifier: Term, name: String, extractor: String | Null)] =
      case Select(q @ Extractor.Name(name), extractor) => (q, name, extractor)
      case Apply(q @ Extractor.Name(extractor), List(Extractor.Name(name))) => (q, name, extractor)
      case q @ Extractor.Name(name) => (q, name, null)

    // the separator is only read in the case using it, so an invalid one is reported once
    val SeparatedBy: PartialFunction[Tree, (element: parser.Symbol.NonEmpty, separator: TypeTree)] =
      case TypeApply(Select(q @ Extractor.Name(name), Names.SeparatedBy), List(separator)) =>
        val decoded = NameTransformer.decode(name)
        val element: parser.Symbol.NonEmpty =
          if q.tpe <:< TypeRepr.of[Token[?, ?, ?]] then parser.Terminal(Printable(decoded))
          else parser.NonTerminal(Printable(decoded))
        (element, separator)

    val Bind: PartialFunction[Tree, Option[Bind]] =
      case bind: Bind => Some(bind)
      case Ident("_") => None

    val Symbol: PartialFunction[Tree, (symbol: parser.Symbol.NonEmpty, bind: Option[Bind], extractor: String | Null)] =
      case Extractor.Terminal(name, bind, extractor) => (parser.Terminal(Printable(name)), bind, extractor)
      case Extractor.NonTerminal(name, bind, extractor) => (parser.NonTerminal(Printable(name)), bind, extractor)

  // helper productions desugared from EBNF are sourced at the pattern they come from; repeated uses of an extractor
  // repeat them, and only the first is kept
  {
    case pattern @ skipTypedOrTest(
          Unapply(
            Select(Extractor.WithoutScope(Extractor.SeparatedBy(element, separatorType)), Names.Unapply),
            _,
            List(Extractor.Bind(bind)),
          ),
        ) =>
      val separator = symbolFromType(separatorType)
      if separator == null then null
      else
        val source = Source(pattern.pos)
        val synthetic = NonTerminal.synthetic("SeparatedBy", element, separator)
        val nonEmpty = NonTerminal.synthetic("SeparatedBy.nonEmpty", element, separator)
        (
          symbol = synthetic,
          binding = (bind = bind, adapt = identity),
          others = List(
            (
              production = Production.Empty(synthetic),
              source = source,
              action = '{ emptyRepeatedStep },
            ),
            (
              production = Production.NonEmpty(synthetic, NEL(nonEmpty)),
              source = source,
              action = '{ reverseStep },
            ),
            (
              production = Production.NonEmpty(nonEmpty, NEL(element)),
              source = source,
              action = '{ headStep },
            ),
            (
              production = Production.NonEmpty(nonEmpty, NEL(nonEmpty, separator, element)),
              source = source,
              action = '{ separatedByStep },
            ),
          ),
        )

    case Extractor.NonTerminal(name, bind, null) =>
      (symbol = NonTerminal(Printable(name)), binding = (bind = bind, adapt = identity), others = Nil)

    case Extractor.Terminal(name, bind, null) =>
      (symbol = Terminal(Printable(name)), binding = (bind = bind, adapt = identity), others = Nil)

    case pattern @ Extractor.Symbol(symbol, bind, Names.Option) =>
      val source = Source(pattern.pos)
      val synthetic = NonTerminal.synthetic("Option", symbol)
      (
        symbol = synthetic,
        binding = (bind = bind, adapt = identity),
        others = List(
          (production = Production.Empty(synthetic), source = source, action = '{ noneStep }),
          (
            production = Production.NonEmpty(synthetic, NEL(symbol)),
            source = source,
            action = '{ someStep },
          ),
        ),
      )

    case pattern @ Extractor.Symbol(symbol, bind, Names.List) =>
      val source = Source(pattern.pos)
      val synthetic = NonTerminal.synthetic("List", symbol)
      (
        symbol = synthetic,
        binding = (bind = bind, adapt = v => '{ $v.asInstanceOf[List[?]].reverse }),
        others = List(
          (production = Production.Empty(synthetic), source = source, action = '{ emptyRepeatedStep }),
          (
            production = Production.NonEmpty(synthetic, NEL(synthetic, symbol)),
            source = source,
            action = '{ repeatedStep },
          ),
        ),
      )
  }
}

// $COVERAGE-ON$

private object ParserExtractors:
  private[parser] object Names:
    final val SelectDynamic = "selectDynamic"
    final val Unapply = "unapply"
    final val List = "List"
    final val Option = "Option"
    final val SeparatedBy = "SeparatedBy"
    final val AsInstanceOf = "$asInstanceOf$"

  // the bodies are inline, and spliced as such: this file has no capture checking, so a user's file with it takes each
  // of the `val`s for a capability, while a lambda built in that file captures nothing
  transparent inline def repeatedStep = (_: ParserCtx, args: RevertedArray[Any]) =>
    val RevertedArray(newElem, currList: List[?]) = args.runtimeChecked
    newElem :: currList

  transparent inline def headStep = (_: ParserCtx, args: RevertedArray[Any]) => List(args.head)

  transparent inline def reverseStep = (_: ParserCtx, args: RevertedArray[Any]) =>
    val RevertedArray(reversed: List[?]) = args.runtimeChecked
    reversed.reverse

  transparent inline def separatedByStep = (_: ParserCtx, args: RevertedArray[Any]) =>
    val RevertedArray(newElem, separator, currList: List[?]) = args.runtimeChecked
    newElem :: separator :: currList

  transparent inline def emptyRepeatedStep = (_: ParserCtx, _: RevertedArray[Any]) => Nil

  transparent inline def someStep = (_: ParserCtx, args: RevertedArray[Any]) => Some(args.head)

  transparent inline def noneStep = (_: ParserCtx, _: RevertedArray[Any]) => None

  val repeatedAction: Action[ParserCtx] = repeatedStep
  val headAction: Action[ParserCtx] = headStep
  val reverseAction: Action[ParserCtx] = reverseStep
  val separatedByAction: Action[ParserCtx] = separatedByStep
  val emptyRepeatedAction: Action[ParserCtx] = emptyRepeatedStep
  val someAction: Action[ParserCtx] = someStep
  val noneAction: Action[ParserCtx] = noneStep
