package halotukozak
package alpaca
package internal
package parser

// capture checking is off here: it compiles, but fails in the scoverage build (`-coverage-out`)
//   https://github.com/halotukozak-com/alpaca/issues/872

import halotukozak.alpaca.internal.lexer.Lexeme
import halotukozak.alpaca.internal.parser.{Tables, *}
import halotukozak.alpaca.internal.{fieldsTpeFrom, refinementTpeFrom, withDefault, RevertedArray, *}
import halotukozak.alpaca.{ErrorHandling, ParserCtx, ParserError, ProductionDefinition, ProductionScope, Result}
import halotukozak.commons.{headOrNull, lastOrNull, Maybe}

import scala.NamedTuple.AnyNamedTuple
import scala.annotation.{publicInBinary, tailrec, unused}
import scala.collection.mutable
import scala.quoted.*

/**
 * Base class for parsers.
 *
 * Users should extend this class and define their grammar rules as `Rule` instances.
 * The parser uses an LR parsing algorithm with automatic parse table generation.
 *
 * @tparam Ctx the parser context type; `Parser` without a type argument uses [[ParserCtx.Empty]]
 */
abstract class Parser[Ctx <: ParserCtx](
  using Ctx withDefault ParserCtx.Empty,
)(using
  tables: Tables[Ctx],
  errorHandling: ErrorHandling[Ctx],
):

  /**
   * The root rule of the grammar.
   *
   * This is the starting point for parsing.
   */
  val root: Rule[?]

  // makes `Rule` a member of every parser, so it needs no import
  export halotukozak.alpaca.Rule

  /**
   * Creates a grammar rule from one or more productions, each a partial function from a pattern of symbols to the
   * rule's value:
   * {{{
   * val Expr: Rule[Int] = rule(
   *   { case (Expr(a), CalcLexer.PLUS(_), CalcLexer.NUMBER(b)) => a + b.value },
   *   { case CalcLexer.NUMBER(n) => n.value },
   * )
   * }}}
   *
   * This is compile-time only; the parser's macro reads the call, which evaluates to nothing.
   */
  inline protected def rule[Value](
    @unused inline productions: (ProductionScope.Of[Ctx] ?=> ProductionDefinition[Value])*,
  ): Rule[Value] =
    null.asInstanceOf[Rule[Value]]

  extension (name: String)
    /**
     * Names a production, so conflict resolution can refer to it as `production.<name>`:
     * {{{
     * "plus" { case (Expr(a), CalcLexer.PLUS(_), Expr(b)) => a + b }
     * }}}
     */
    inline protected def apply[Value](production: ProductionDefinition[Value]): production.type = production

  /**
   * Parses a list of lexemes using the defined grammar.
   *
   * The result type is inferred from the root rule. Input that does not match the grammar is not thrown as an
   * exception: it comes back as a [[Result.Failure]] listing the [[ParserError]]s.
   *
   * @tparam LexemeFields the lexer context's fields, which the lexemes carry; the errors carry them too, so
   *                      `error.unexpected.?>(_.line)` compiles when they have a `line`
   * @param lexemes the list of lexemes to parse
   * @return the value the root rule produced, or the errors that stopped the parser, with the context either way
   */
  def parse[LexemeFields <: AnyNamedTuple](lexemes: List[Lexeme[?, ?] withFields LexemeFields]): Result[
    Ctx,
    ParserError withFields LexemeFields,
    root.type match { case Rule[result] => result },
  ] = parseResult(lexemes)

  /**
   * Parses a list of lexemes using the defined grammar.
   *
   * This method builds the parse table at compile time and uses it to
   * parse the input lexemes using an LR parsing algorithm.
   *
   * @tparam R            the result type
   * @tparam LexemeFields the lexer context's fields, which the lexemes and the returned errors carry
   * @param lexemes the list of lexemes to parse
   * @return the value the root rule produced, or the errors met on the way, with the context either way; when the
   *         context's [[ErrorHandling]] skipped past the errors, the value is the failure's `recovered`
   */
  @publicInBinary private[alpaca] def parseResult[R, LexemeFields <: AnyNamedTuple](
    lexemes: List[Lexeme[?, ?] withFields LexemeFields],
  ): Result[Ctx, ParserError withFields LexemeFields, R] = {
    enum Node:
      case Result(value: Any)
      case Token(lexeme: Lexeme[?, ?])

      def get: Any = this match
        case Node.Result(value) => value
        case Node.Token(lexeme) => lexeme

    var ctx = tables.initialCtx()

    val stateStack = mutable.ArrayDeque.empty[Int]
    val nodeStack = mutable.ArrayDeque.empty[Node]
    stateStack += 0
    nodeStack += Node.Result(null)
    val errors = mutable.ListBuffer.empty[ParserError withFields LexemeFields]

    // The accepted root node, or `null` when an error stopped the parser.
    @tailrec def loop(remaining: List[Lexeme[?, ?] withFields LexemeFields]): Maybe[Node] = {
      val (current, nextSymbol) = remaining match
        case Nil => (Lexeme.EOF, Symbol.EOF)
        case head :: _ => (head, Terminal(Printable(head.name)))
      tables.parseTable.get(stateStack.last, nextSymbol) match {
        case null =>
          val last = if remaining.isEmpty then lexemes.lastOrNull else null
          val expectedTerminals = tables.parseTable.expectedTerminals(stateStack)
          val expected = expectedTerminals
            .map[String | ParserError.EndOfInput]:
              case Symbol.EOF => ParserError.EndOfInput
              case terminal => terminal.displayName.raw
          val error = ParserError(remaining.headOrNull, expected, last)
          errors += error
          // the end of the input cannot be skipped
          val handled = errorHandling(ctx, error)
          ctx = handled.ctx
          handled.strategy match
            case ErrorHandling.Strategy.SkipOne if remaining.nonEmpty => loop(remaining.tail)
            case ErrorHandling.Strategy.SkipToNextMatch if remaining.nonEmpty =>
              loop(remaining.tail.dropWhile(lexeme => !expectedTerminals.contains(Terminal(Printable(lexeme.name)))))
            case _ => null

        case RuntimeAction.Shift(gotoState) =>
          stateStack += gotoState
          nodeStack += Node.Token(current)
          loop(if remaining.isEmpty then Nil else remaining.tail)

        case RuntimeAction.Reduce(rule) =>
          val production = rule.production
          val size = production.size
          val uncoveredState = stateStack(stateStack.size - 1 - size)

          if production.lhs == Symbol.Start && uncoveredState == 0 then nodeStack.last
          else {
            val top = nodeStack.size - 1
            val children = Array.better.tabulate(size)(index => nodeStack(top - index).get)
            stateStack.dropRightInPlace(size)
            nodeStack.dropRightInPlace(size)

            val gotoState = tables.parseTable.goto(uncoveredState, production.lhs)
            val result = rule.action(ctx, RevertedArray(children)) match
              case updated: CtxUpdated[Ctx @unchecked] =>
                ctx = updated.ctx
                updated.value
              case value => value
            stateStack += gotoState
            nodeStack += Node.Result(result)
            loop(remaining)
          }
      }
    }

    // the accepted root is the start rule's value, never a token
    val value: Option[R] = Option(loop(lexemes)).map: root =>
      val Node.Result(result) = root.runtimeChecked
      result.asInstanceOf[R]

    errors.toList match
      case Nil => Result.Success(ctx, value.get)
      case first :: rest => Result.Failure(ctx, value, ::(first, rest))
  }

// $COVERAGE-OFF$
@publicInBinary private[alpaca] def productionImpl[P <: Parser[?]: Type](using Quotes): Expr[ProductionSelector] =
  reporting {
    import quotes.reflect.*
    val rules = TypeRepr
      .of[P]
      .typeSymbol
      .declarations
      .iterator
      .map(_.tree)
      .collect:
        case rule: ValOrDefDef if rule.tpt.tpe <:< TypeRepr.of[Rule[?]] => rule

    val extractName: PartialFunction[Term, Seq[String]] =
      case RuleCall(productions) =>
        productions.flatMap:
          case dropInlined(Lambda(_ :: Nil, dropInlined(NamedProductionCall((name, _))))) =>
            name.asExprOf[String].value
          case _ => None

    val fields = rules
      .flatMap:
        case _: DefDef => Nil
        case DefinitionRhs(_, rhs) => extractName.applyOrElse(rhs, _ => Nil)
        case _ =>
          error(show"Define resolutions as the last field of the parser.", Position.ofMacroExpansion)
      .map(name => (name, TypeRepr.of[alpaca.Production]))
      .toList

    (refinementTpeFrom(fields).asType, fieldsTpeFrom(fields).asType).runtimeChecked match
      case ('[refinement], '[fields]) =>
        '{ null.asInstanceOf[ProductionSelector { type Fields = fields } & refinement] }
  }
