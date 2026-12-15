package halotukozak
package alpaca
package internal
package parser

// capture checking is off here: `tables.parseTable` does not conform to `RuntimeTable[Ctx]` under capture checking
//   https://github.com/halotukozak-com/alpaca/issues/868

import halotukozak.alpaca.internal.Csv.toCsv
import halotukozak.alpaca.internal.lexer.Token
import halotukozak.mcodec.MCodec

import scala.annotation.publicInBinary
import scala.collection.immutable.VectorMap
import scala.quoted.*
import scala.quoted.QuotedFactoryGivens.given
import scala.reflect.NameTransformer

/**
 * An opaque type containing the parse table for the parser, and the factory of its initial context.
 *
 * The parse table is used to drive the LR parsing algorithm; its reductions carry the semantic actions of their
 * productions. It is generated at compile time by analyzing the grammar rules. The initial
 * context is built from the default values of the context's fields.
 *
 * @tparam Ctx the parser context type
 */
opaque type Tables[Ctx <: ParserCtx] = (parseTable: RuntimeTable[Ctx], initialCtx: () => Ctx)

object Tables:
  /**
   * Automatically generates parse and action tables from a parser definition.
   *
   * This given instance triggers compile-time macro expansion to analyze
   * the parser's grammar rules and generate the necessary tables.
   *
   * @tparam Ctx the parser context type
   * @return the generated parse and action tables, and the initial context factory
   */
  inline given [Ctx <: ParserCtx]: Tables[Ctx] = ${ createTablesImpl[Ctx] }

  extension [Ctx <: ParserCtx](tables: Tables[Ctx])
    private[alpaca] def parseTable: RuntimeTable[Ctx] = tables.parseTable
    private[alpaca] def initialCtx: () => Ctx = tables.initialCtx

/**
 * Macro implementation that builds parse and action tables at compile time.
 *
 * This is a complex macro that:
 * 1. Extracts grammar rules from the parser definition
 * 2. Converts them to productions with semantic actions
 * 3. Constructs the LR parse table
 * 4. Generates debug output if enabled
 *
 * Note on collection choices (#466): `table`/`rules`/`productions` are deliberately
 * materialized to `List` rather than kept lazy (`View`/`Iterator`) because each is traversed
 * multiple times downstream (productions extraction, root lookup, parse/action table
 * construction) -- a lazy view would just re-run the macro-tree-walking computation behind it
 * on every one of those traversals instead of once, a pessimization rather than a speedup.
 * The actual compile-time cost found here wasn't the collection *type* but a collection being
 * rebuilt on every call: `findProduction`'s lookup maps were reconstructed from the full
 * production list on every `.after`/`.before` reference instead of once -- see that function.
 *
 * @tparam Ctx the parser context type
 * @param quotes the Quotes instance
 * @return an expression containing the parse and action tables, and the initial context factory
 */
// $COVERAGE-OFF$
@publicInBinary private[parser] def createTablesImpl[Ctx <: ParserCtx: Type](
  using quotes: Quotes,
): Expr[(parseTable: RuntimeTable[Ctx], initialCtx: () => Ctx)] = {
  import quotes.reflect.*
  given Diagnostics = Diagnostics()
  val initialCtx = fromDefaults[Ctx]
  val parserSymbol = Symbol.spliceOwner.owner.owner
  val parserTpe = parserSymbol.typeRef

  parserTpe.asType match {
    case '[type p <: Parser[Ctx]; p] =>
      val parserName = Printable(declaredName(parserSymbol))
      val exportName = exportId(parserName.raw)

      val symbolExtractor = extractEBNFAndAction[Ctx]
      def symbolOf(pattern: Tree) = symbolExtractor
        .applyOrElse(
          pattern,
          _ =>
            error(
              show"Each element of a production's pattern must be a token or rule extractor, as in `MyLexer.NUM(n)`, `MyLexer.PLUS(_)`, `Expr(e)` or `Expr.List(es)`",
              pattern.pos,
            ): Null,
        )

      def extractEBNF(ruleName: String): PartialFunction[Term, Seq[ProductionWithAction[Ctx]]] = {
        case RuleCall(cases) =>
          def createAction(scope: Symbol, bindings: Seq[Binding[Bind]], rhs: Term) = createLambda[Action[Ctx]]:
            case (methSym, (ctx: Term) :: (param: Term) :: Nil) =>
              val paramExpr = param.asExprOf[RevertedArray[Any]]
              // each bound value is adapted once, before the action body
              val bound = bindings.iterator.zipWithIndex
                .collect:
                  case ((Some(bind), adapt), idx) =>
                    val adapted = adapt('{ $paramExpr(${ Expr(idx) }) })
                    bind.symbol.termRef.widen.asType match
                      case '[t] => (bind = bind.symbol, value = '{ $adapted.asInstanceOf[t] }.asTerm)
                .toList
              ValDef.let(methSym, bound.map(_.value)): refs =>
                val locals = bound.map(_.bind).zip(refs).map((bind, ref) => (find = bind, replace = ref))
                // an action that assigns context fields hands the updated context back with its value
                val assigning = assignsCtx(rhs)
                threadCtx[Ctx, Any, Any](
                  methSym,
                  ctx.asExprOf[Ctx],
                  scope,
                  replaceRefs(locals*).transformTerm(rhs)(methSym),
                )((body, updated) => if !assigning then body else '{ CtxUpdated[Ctx]($body, $updated) }).asTerm

          // the production with its name, if it is named
          def extractProductionName(production: Term): (Tree, ValidName | Null) = production match
            case NamedProductionCall((name, named)) =>
              name.asExprOf[String].value match
                case Some(value) => named -> value.asInstanceOf[ValidName]
                case None =>
                  error(show"A production name must be a string literal, as in `\"plus\" { case ... }`", name.pos)
                  named -> null
            case _ => production -> null

          cases.iterator
            .flatMap:
              // the scope the production binds, which its `ctx` reads
              case dropInlined(Lambda(scope :: Nil, dropInlined(production))) =>
                Some((scope.symbol, extractProductionName(production)))
              case other =>
                error(show"Unexpected production definition: $other", other.pos)
            .flatMap:
              case (scope, (Lambda(_, Match(_, List(caseDef))), name)) => Some((scope, caseDef, name))
              case (_, (l @ Lambda(_, Match(_, _)), _)) =>
                error(
                  show"""Each production must have exactly one case. Split multiple cases into separate productions:
                    |  rule(
                    |    { case (a(x)) => ... },
                    |    { case (b(y)) => ... }
                    |  )""".trimMargin,
                  l.pos,
                )
              case (_, (other, _)) =>
                error(show"Unexpected production definition: $other", other.pos)
            .flatMap:
              case (_, c @ CaseDef(_, Some(_), _), _) =>
                error(show"Guards are not supported yet", c.pos)
              // Tuple1
              case (scope, c @ CaseDef(skipTypedOrTest(pattern @ Unapply(_, _, List(_))), None, rhs), name) =>
                symbolOf(pattern) match
                  case null => Nil
                  case (symbol, binding, others) =>
                    val production =
                      Production.NonEmpty(NonTerminal(Printable(ruleName)), NEL(symbol), Printable.nullable(name))
                    (
                      production = production,
                      source = Source(c.pos),
                      action = createAction(scope, List(binding), rhs),
                    ) :: others

              // TupleN, N > 1
              case (scope, c @ CaseDef(skipTypedOrTest(Unapply(_, _, patterns)), None, rhs), name) =>
                val elements = patterns.map(symbolOf)
                if elements.contains(null) then Nil
                else
                  val (symbols, bindings, others) = elements.map(_.nn).unzip3(using _.toTuple)
                  val production =
                    Production.NonEmpty(
                      NonTerminal(Printable(ruleName)),
                      NEL(symbols.head, symbols.tail*),
                      Printable.nullable(name),
                    )
                  (production = production, source = Source(c.pos), action = createAction(scope, bindings, rhs)) ::
                    others.flatten
              case (_, c, _) =>
                error(
                  show"A production must match a token or rule extractor, or a tuple of them, as in `case (Expr(a), MyLexer.PLUS(_), Expr(b))`",
                  c.pattern.pos,
                )
            .toList
      }

      val rules = parserTpe.typeSymbol.declarations.iterator
        .map(_.tree)
        .collect:
          case rule: ValOrDefDef if rule.tpt.tpe <:< TypeRepr.of[Rule[?]] => rule

      val definitions = rules
        .flatMap:
          case rule: DefDef =>
            error(
              show"Rule ${Printable(rule.name)} must be declared with `val`; parameterized rules aren't supported yet",
              rule.pos,
            )
          case DefinitionRhs(ruleName, rhs) =>
            extractEBNF(ruleName).applyOrElse(
              rhs,
              _ =>
                error(
                  show"Cannot read the productions of rule ${Printable(ruleName)}: define it with a `rule(...)` call.",
                  rhs.pos,
                )
                Nil,
            )
          case other: ValOrDefDef =>
            errorAndAbort(
              show"Cannot read the definition of rule ${Printable(other.name)}. Enable -Yretain-trees compiler flag",
              other.pos,
            )
        .toList
        .tap: _ =>
          // a rule reported as unreadable stops the expansion before the errors that would only follow from its
          // productions missing (e.g. "No root rule defined")
          abortOnErrors()

      val table = definitions
        .distinctBy(_.production)
        .tap: table =>
          // csv may be not the best format for this due to the commas
          logger.toFile(s"${parserName.raw}/actionTable.dbg.csv", true)(
            table.map(t => (production = t.production, action = t.action)).toCsv,
          )

      val sources = table.iterator.map(p => p.production -> p.source).toMap

      val productions = table
        .map(_.production)
        .tap: table =>
          logger.toFile(s"${parserName.raw}/productions.dbg", true)(table.mkShow("\n"))
        .tap: productions =>
          given MCodec[Production] = Production.exportCodec(sources)
          JsonExport.maybeWrite(exportName, "productions", productions)

      // two equal productions would share one action, so each one the user writes must be new; the ones desugared from
      // the same EBNF extractor are equal by design
      for
        case first :: others <- definitions
          .filter(definition => definition.production.name == null && !definition.production.lhs.isSynthetic)
          .duplicatesBy(_.production)
        duplicate <- others
      do
        error(
          show"Production ${duplicate.production} is already defined at line ${first.source.line + 1}",
          duplicate.source.toPosition.getOrElse(Position.ofMacroExpansion),
        )

      // a name has to pick out a single production whether or not the resolutions refer to it
      for
        case first :: others <- definitions.filter(_.production.name != null).duplicatesBy(_.production.name)
        duplicate <- others
      do
        error(
          show"Production name '${duplicate.production.name.nn}' is already used by ${first.production}; give each production its own name",
          duplicate.source.toPosition.getOrElse(Position.ofMacroExpansion),
        )
      abortOnErrors()

      // Built once and reused by every findProduction call below, instead of once per call --
      // findProduction runs once per `.after`/`.before` reference in the grammar's conflict
      // resolutions, and rebuilding both maps from the full production list on every one of
      // those calls is wasted work that scales with resolutions × productions for no reason.
      // keyed by the encoded name, since that is what `production.<name>` passes to `selectDynamic`; decoding the
      // selected name instead would conflate a production named "-" with one named "$minus"
      val productionsByName = productions
        .filter(_.name != null)
        .groupBy(production => NameTransformer.encode(production.name.nn.raw))

      val productionsByRhs = productions.groupBy(_.rhs)

      // `null` when the reference is reported as invalid, so that only the resolution using it is skipped
      def findProduction(call: Expr[alpaca.Production]): Production | Null = call match {
        case '{ ($_ : ProductionSelector).selectDynamic(${ Expr(name) }).$asInstanceOf$[i] } =>
          productionsByName.getOrElse(name, Nil) match
            case production :: Nil => production
            case Nil =>
              error(
                show"Production with name '${Printable(NameTransformer.decode(name))}' not found",
                call.asTerm.pos,
              )
            case candidates =>
              error(
                show"Production names ${candidates.map(_.name.nn).mkShow("'", "', '", "'")} are the same Scala name, so `production.<name>` cannot tell them apart; rename all but one",
                call.asTerm.pos,
              )

        // `p` refers to the outer type: fresh type variables aren't inferred through opaque types (scala/scala3#21889)
        case '{ alpaca.Production[`p`](${ Varargs(rhs) }*)(using $_) } =>
          // the outer Apply is the using-scope application; report at `Production(...)` itself
          def pos = call.asTerm.runtimeChecked match
            case Apply(production, _) => production.pos
          val args = rhs
            .map[parser.Symbol.NonEmpty | Null]:
              case '{ type ruleType <: Rule[?]; $_ : ruleType }
                  if TypeRepr.of[ruleType].termSymbol.maybeOwner == parserTpe.typeSymbol =>
                NonTerminal(Printable(TypeRepr.of[ruleType].termSymbol.name))
              case arg @ '{ type ruleType <: Rule[?]; $_ : ruleType } if TypeRepr.of[ruleType].termSymbol.exists =>
                val rule = TypeRepr.of[ruleType].termSymbol
                // an alias (`val someRule = OtherParser.Expr`) only carries its own symbol, not the rule it refers to
                if rule.owner.isClassDef && rule.owner.typeRef <:< TypeRepr.of[Parser[?]] then
                  error(
                    show"Rule ${Printable(rule.name)} belongs to another parser, ${Printable(declaredName(rule.owner))}; `Production(...)` in the resolutions of $parserName can only refer to $parserName's rules",
                    arg.asTerm.pos,
                  )
                else
                  error(
                    show"${Printable(rule.name)} is not declared in a parser; `Production(...)` in the resolutions of $parserName can only refer to $parserName's rules directly, as in `Production($parserName.<rule>, ...)`",
                    arg.asTerm.pos,
                  )
              case '{ type name <: ValidName; $_ : Token[name, ?, ?] } => Terminal(Printable(ValidName.from[name]))
              case other =>
                error(
                  show"Arguments of `Production(...)` must be rules or tokens of this parser",
                  other.asTerm.pos,
                )
            .toList

          // every invalid argument is reported above; looking up the RHS without it would only add a bogus error
          if args.contains(null) then null
          else
            val symbols = args.map(_.nn)
            productionsByRhs.getOrElse(NEL.unsafe(symbols), Nil) match
              case production :: Nil => production
              case Nil => error(show"Production with RHS '${symbols.mkShow(" ")}' not found", pos)
              case candidates =>
                error(
                  show"""Production with RHS '${symbols.mkShow(" ")}' is ambiguous, it matches:
                        |${candidates.mkShow("  ", "\n  ", "")}
                        |Name the production you mean and refer to it with `production.<name>`""".trimMargin,
                  pos,
                )

        case definition =>
          error(
            show"Refer to a production with `production.<name>` or `Production(<symbols>...)`",
            definition.asTerm.pos,
          )
      }

      val givenResolutions: Option[Term] = Implicits.search(TypeRepr.of[Resolutions[p]]) match
        case _: NoMatchingImplicits => None
        case failure: ImplicitSearchFailure => errorAndAbort(failure.explanation.showRaw, Position.ofMacroExpansion)
        case success: ImplicitSearchSuccess => Some(success.tree)

      // a missing given just means no resolutions; any other failure to read them is reported where they're defined,
      // since silently ignoring them would surface later as a seemingly unresolved conflict
      val resolutionExprs = givenResolutions match {
        case None => Nil
        case Some(givenRef) =>
          val givenSymbol = givenRef.symbol

          def unsupported(pos: Position): Nothing = errorAndAbort(
            show"""Cannot read the conflict resolutions of $parserName.
                  |Define them directly with a call to `Resolutions`, e.g.:
                  |  given Resolutions[$parserName.type] = Resolutions(...)""".trimMargin,
            pos,
          )

          val rhs = givenSymbol.tree match
            case DefinitionRhs(_, rhs) => rhs
            case definition => unsupported(definition.pos)

          rhs.asExprOf[Resolutions[p]] match
            case '{ Resolutions[`p`](${ Varargs(resolutionExprs) }*) } => resolutionExprs
            case _ => unsupported(rhs.pos)
      }

      def extractKey(expr: Expr[alpaca.Production | Token[?, ?, ?]]): ConflictKey | Null = expr match
        case '{ $prod: alpaca.Production } =>
          val production = findProduction(prod)
          if production == null then null else ConflictKey.Reduction(production)
        case '{ $_ : Token[name, ?, ?] } => ConflictKey.Shift(Printable(ValidName.from[name]))

      // `before` and `after` are defined twice: in the companions of `Production` and of `Token`
      def resolutionMethods(name: String): Set[Symbol] =
        Set(TypeRepr.of[alpaca.Production.type], TypeRepr.of[Token.type]).flatMap(_.termSymbol.declaredMethod(name))

      val afterMethods = resolutionMethods("after")
      val beforeMethods = resolutionMethods("before")

      def keyOf(term: Term) = extractKey(term.asExprOf[alpaca.Production | Token[?, ?, ?]])

      // each rule remembers the `.before(...)`/`.after(...)` argument it came from, so errors about it can point there;
      // kept in declaration order, so a cycle is searched from the first declared rule and reported at the one closing it
      val conflictResolutionTable = ConflictResolutionTable(
        resolutionExprs.iterator
          // matched without the scope lambda, as the arguments may refer to its parameter
          .map(_.asTerm)
          .map:
            case Lambda(List(_), body) => body
            case other => other
          // the receiver is read once and every argument is read, so each invalid reference is reported once; a rule
          // with an invalid side is skipped
          .flatMap:
            case Apply(Apply(TypeApply(Apply(method, receiver :: Nil), _), Typed(Repeated(others, _), _) :: Nil), _)
                if afterMethods(method.symbol) =>
              val afterKey = keyOf(receiver)
              others.map(before => (keyOf(before), afterKey, Source(before.pos)))
            case Apply(Apply(TypeApply(Apply(method, receiver :: Nil), _), Typed(Repeated(others, _), _) :: Nil), _)
                if beforeMethods(method.symbol) =>
              val beforeKey = keyOf(receiver)
              others.map(after => (beforeKey, keyOf(after), Source(after.pos)))
            case other =>
              error(
                show"Each conflict resolution must be a direct `x.before(...)` or `x.after(...)` call",
                other.pos,
              )
          .foldLeft(VectorMap.empty[ConflictKey, Map[ConflictKey, Source]]):
            case (table, (before: ConflictKey, after: ConflictKey, source)) =>
              table + (before -> (table.getOrElse(before, VectorMap.empty) + (after -> source)))
            case (table, _) => table,
      ).tap: table =>
        logger.toFile(s"${parserName.raw}/conflictResolutions.dbg", true)(table)
        logger.toFile(s"${parserName.raw}/conflictResolutions.mmd", true)(table.toMermaid.showRaw)
        // with a resolution skipped, the conflicts it would resolve must not be reported as unresolved
        abortOnErrors()
        table.verifyNoConflicts()

      val root = table
        .collectFirst:
          case (production = p @ Production.NonEmpty(lhs, _, _)) if lhs == NonTerminal(Printable("root")) => p
        .getOrElse:
          errorAndAbort(
            show"No root rule defined in $parserName. Define a root rule: val root: Rule[Any] = rule { ... }",
            // the parser declaration itself, which is where the root rule is missing
            Position.ofMacroExpansion,
          )

      // the synthetic start production stands for the root rule
      val start = Production.NonEmpty(parser.Symbol.Start, NEL(root.lhs))
      val allSources = sources.updated(start, sources(root))

      val parseTable =
        ParseTable(start :: table.map(_.production), allSources, conflictResolutionTable)
          .tap: parseTable =>
            logger.toFile(s"${parserName.raw}/parseTable.dbg.csv", true)(parseTable.toCsv)
          .tap: parseTable =>
            given MCodec[Production] = Production.exportCodec(allSources)
            JsonExport.maybeWrite(exportName, "table", parseTable)
          .toRuntime(table.iterator.map(entry => entry.production -> entry.action).toMap)

      // referenced only to avoid an unused-implicit warning; kept lazy and never forced,
      // since eagerly forcing it here (during Tables[Ctx] construction, i.e. during the
      // parser object's own <init>) would deadlock against `given Resolutions[P]` instances
      // that refer back to the parser object (e.g. via `Production(MyParser.SomeRule, ...)`)
      val referenceGivenResolutions: Expr[Unit] = givenResolutions match
        case Some(givenRef) => '{ lazy val _ = ${ givenRef.asExprOf[Resolutions[p]] } }
        case None => '{ () }

      '{
        $referenceGivenResolutions
        // bound first: inlined right into the tuple, it does not pass the user's separation checking
        // TODO: inline it into the tuple on Scala 3.10, https://github.com/halotukozak-com/alpaca/issues/878
        val init = $initialCtx
        (parseTable = $parseTable, initialCtx = init)
      }
  }
}
// $COVERAGE-ON$
