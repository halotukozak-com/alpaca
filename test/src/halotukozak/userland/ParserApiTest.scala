package halotukozak.userland

import halotukozak.alpaca.*
import halotukozak.commons.{?>}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scala.collection.mutable

final class ParserApiTest extends AnyFunSuite with Matchers:
  type R = Unit | Int | List[Int] | (String, Option[List[Int]])

  val CalcLexer = lexer:
    case " " => Token.Ignored
    case "\\t" => Token.Ignored
    case id @ "[a-zA-Z_][a-zA-Z0-9_]*" => Token["ID"](id)
    case "\\+" => Token["PLUS"]
    case "-" => Token["MINUS"]
    case "\\*" => Token["TIMES"]
    case "/" => Token["DIVIDE"]
    case "=" => Token["ASSIGN"]
    case "," => Token["COMMA"]
    case parenthesis @ ("\\(" | "\\)") => Token[parenthesis.type]
    case number @ "\\d+" => Token["NUMBER"](number.toInt)
    case "#.*" => Token.Ignored
    case "\n+" => Token.Ignored

  case class CalcContext(
    names: mutable.Map[String, Int] = mutable.Map.empty,
    errors: mutable.ListBuffer[(tpe: String, value: Any, line: Int)] = mutable.ListBuffer.empty,
  ) extends ParserCtx

  object CalcApiParser extends Parser[CalcContext]:
    val Expr: Rule[Int] = rule(
      "plus" { case (Expr(expr1), CalcLexer.PLUS(_), Expr(expr2)) => expr1 + expr2 },
      "minus" { case (Expr(expr1), CalcLexer.MINUS(_), Expr(expr2)) => expr1 - expr2 },
      { case (Expr(expr1), CalcLexer.TIMES(_), Expr(expr2)) => expr1 * expr2 },
      { case (Expr(expr1), CalcLexer.DIVIDE(_), Expr(expr2)) => expr1 / expr2 },
      { case (CalcLexer.MINUS(_), Expr(expr)) => -expr },
      { case (CalcLexer.`\\(`(_), Expr(expr), CalcLexer.`\\)`(_)) => expr },
      { case CalcLexer.NUMBER(expr) => expr.value },
      { case CalcLexer.ID(id) =>
        ctx.names.getOrElse(
          id.value, {
            ctx.errors.append(("undefined", id, id.line));
            0
          },
        )
      },
    )
    val ArgList: Rule[List[Int]] = rule(
      { case (Expr(expr), CalcLexer.COMMA(_), ArgList(exprs)) => expr :: exprs },
      { case Expr(expr) => expr :: Nil },
    )
    val Statement: Rule[R] = rule(
      { case (CalcLexer.ID(id), CalcLexer.ASSIGN(_), Expr(expr)) => ctx.names(id.value) = expr },
      { case (CalcLexer.ID(id), CalcLexer.`\\(`(_), ArgList.Option(argList), CalcLexer.`\\)`(_)) =>
        (id.value, argList)
      },
      { case Expr(expr) => expr },
    )
    val root = rule:
      case Statement(stmt) => stmt

  given Resolutions[CalcApiParser.type] = Resolutions(
    Production(CalcLexer.MINUS, CalcApiParser.Expr)
      .before(CalcLexer.DIVIDE, CalcLexer.TIMES, CalcLexer.PLUS, CalcLexer.MINUS),
    Production(CalcApiParser.Expr, CalcLexer.DIVIDE, CalcApiParser.Expr)
      .before(CalcLexer.DIVIDE, CalcLexer.TIMES, CalcLexer.PLUS, CalcLexer.MINUS),
    Production(CalcApiParser.Expr, CalcLexer.TIMES, CalcApiParser.Expr)
      .before(CalcLexer.DIVIDE, CalcLexer.TIMES, CalcLexer.PLUS, CalcLexer.MINUS),
    production.plus.before(CalcLexer.PLUS, CalcLexer.MINUS),
    production.plus.after(CalcLexer.TIMES, CalcLexer.DIVIDE),
    production.minus.before(CalcLexer.PLUS, CalcLexer.MINUS),
    production.minus.after(CalcLexer.TIMES, CalcLexer.DIVIDE),
  )

  test("basic recognition of various tokens and literals") {
    CalcApiParser.parse(CalcLexer.tokenize("a = 3 + 4 * (5 + 6)").getOrThrow) should matchPattern:
      case Result.Success(ctx: CalcContext, _) if ctx.names("a") == 47 =>

    CalcApiParser.parse(CalcLexer.tokenize("3 + 4 * (5 + 6)").getOrThrow) should matchPattern:
      case Result.Success(_, 47) =>
  }

  test("an undefined name is reported on its line") {
    CalcApiParser.parse(CalcLexer.tokenize("a +\n\nb").getOrThrow) should matchPattern:
      case Result.Success(ctx: CalcContext, 0)
          if ctx.errors.map(error => (error.tpe, error.line)) == List(("undefined", 1), ("undefined", 3)) =>
  }

  test("Option of a rule is None when absent and Some of its value when present") {
    CalcApiParser.parse(CalcLexer.tokenize("a()").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", None)) =>

    CalcApiParser.parse(CalcLexer.tokenize("a(2+3)").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", Some(Seq(5)))) =>

    CalcApiParser.parse(CalcLexer.tokenize("a(2+3,4+5)").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", Some(Seq(5, 9)))) =>
  }

  test("ebnf Option on a token") {
    object TokenOptionParser extends Parser[CalcContext]:
      val root = rule:
        case (CalcLexer.NUMBER.Option(number), CalcLexer.ID(id)) => (id.value, number.map(_.value))

    TokenOptionParser.parse(CalcLexer.tokenize("a").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", None)) =>

    TokenOptionParser.parse(CalcLexer.tokenize("1 a").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", Some(1))) =>
  }

  test("ebnf Option on a token as the whole pattern") {
    object LoneTokenOptionParser extends Parser[CalcContext]:
      // returns values rather than lexemes: a rule typed by a lexeme (`Rule[CalcLexer.NUMBER.LexemeTpe]`)
      // crashes the compiler's -Wsafe-init checker, independently of EBNF
      val root = rule:
        case CalcLexer.NUMBER.Option(number) => number.map(_.value)

    LoneTokenOptionParser.parse(CalcLexer.tokenize("").getOrThrow) should matchPattern:
      case Result.Success(_, None) =>

    LoneTokenOptionParser.parse(CalcLexer.tokenize("7").getOrThrow) should matchPattern:
      case Result.Success(_, Some(7)) =>
  }

  test("ebnf List on a token") {
    object TokenListParser extends Parser[CalcContext]:
      val root = rule:
        case (CalcLexer.NUMBER.List(numbers), CalcLexer.ID(id)) => (id.value, numbers.map(_.value))

    TokenListParser.parse(CalcLexer.tokenize("a").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", Nil)) =>

    TokenListParser.parse(CalcLexer.tokenize("1 2 3 a").getOrThrow) should matchPattern:
      case Result.Success(_, ("a", List(1, 2, 3))) =>
  }

  test("ebnf SeparatedBy on a token") {
    object TokenSeparatedByParser extends Parser[CalcContext]:
      val root = rule:
        case (CalcLexer.`\\(`(_), CalcLexer.NUMBER.SeparatedBy[CalcLexer.COMMA](items), CalcLexer.`\\)`(_)) =>
          items.collect[Any] { case lexeme: Lexeme[?, ?] if lexeme.name == "NUMBER" => lexeme.value }

    TokenSeparatedByParser.parse(CalcLexer.tokenize("()").getOrThrow) should matchPattern:
      case Result.Success(_, Nil) =>

    TokenSeparatedByParser.parse(CalcLexer.tokenize("(1, 2, 3)").getOrThrow) should matchPattern:
      case Result.Success(_, List(1, 2, 3)) =>
  }

  test("ebnf List keeps source order") {
    object ListOrderParser extends Parser[CalcContext]:
      val Num = rule:
        case CalcLexer.NUMBER(n) => n.value

      val root: Rule[List[Int]] = rule:
        case Num.List(numbers) => numbers

    for input <- List("", "1", "1 2", "1 2 3 4 5") do
      ListOrderParser.parse(CalcLexer.tokenize(input).getOrThrow).toOption shouldBe
        Some(input.split(' ').filter(_.nonEmpty).map(_.toInt).toList)
  }

  test("ebnf List on a token as the whole pattern") {
    object LoneTokenListParser extends Parser[CalcContext]:
      val root = rule:
        case CalcLexer.NUMBER.List(numbers) => numbers.map(_.value)

    LoneTokenListParser.parse(CalcLexer.tokenize("").getOrThrow) should matchPattern:
      case Result.Success(_, Nil) =>

    LoneTokenListParser.parse(CalcLexer.tokenize("7").getOrThrow) should matchPattern:
      case Result.Success(_, List(7)) =>

    LoneTokenListParser.parse(CalcLexer.tokenize("3 1 2").getOrThrow) should matchPattern:
      case Result.Success(_, List(3, 1, 2)) =>
  }

  test("ebnf Lists nested in tuples and in each other keep source order") {
    object NestedListParser extends Parser[CalcContext]:
      val Group: Rule[List[Int]] = rule:
        case (CalcLexer.`\\(`(_), CalcLexer.NUMBER.List(numbers), CalcLexer.`\\)`(_)) => numbers.map(_.value)

      val root = rule:
        case (CalcLexer.NUMBER.List(before), CalcLexer.ID(_), Group.List(groups), CalcLexer.ID(_), Group.List(after)) =>
          (before.map(_.value), groups, after)

    NestedListParser.parse(CalcLexer.tokenize("a b").getOrThrow) should matchPattern:
      case Result.Success(_, (Nil, Nil, Nil)) =>

    NestedListParser.parse(CalcLexer.tokenize("1 2 a (3 4) () (5) b (6 7 8)").getOrThrow) should matchPattern:
      case Result.Success(_, (List(1, 2), List(List(3, 4), Nil, List(5)), List(List(6, 7, 8)))) =>
  }

  test("ebnf SeparatedBy keeps elements and separators in source order") {
    object SeparatedOrderParser extends Parser[CalcContext]:
      val Num = rule:
        case CalcLexer.NUMBER(n) => n.value

      val root = rule:
        case (
              Num.SeparatedBy[CalcLexer.COMMA](items),
              CalcLexer.ID(_),
              CalcLexer.NUMBER.SeparatedBy[CalcLexer.PLUS](tokens),
            ) =>
          def show(item: Any) = item match
            case lexeme: Lexeme[?, ?] if lexeme.name == "NUMBER" => lexeme.value.toString
            case lexeme: Lexeme[?, ?] => lexeme.name
            case other => other.toString
          (items.map(show), tokens.map(show))

    SeparatedOrderParser.parse(CalcLexer.tokenize("a").getOrThrow) should matchPattern:
      case Result.Success(_, (Nil, Nil)) =>

    SeparatedOrderParser.parse(CalcLexer.tokenize("1 a 2").getOrThrow) should matchPattern:
      case Result.Success(_, (List("1"), List("2"))) =>

    SeparatedOrderParser.parse(CalcLexer.tokenize("1, 2, 3 a 4 + 5").getOrThrow) should matchPattern:
      case Result.Success(_, (List("1", "COMMA", "2", "COMMA", "3"), List("4", "PLUS", "5"))) =>
  }

  test("ebnf extractors used in several productions share their productions") {
    object SharedExtractorsParser extends Parser[CalcContext]:
      val root: Rule[String] = rule(
        { case (CalcLexer.NUMBER.List(numbers), CalcLexer.PLUS(_)) => s"list plus ${numbers.map(_.value).mkString(",")}" },
        { case (CalcLexer.NUMBER.List(numbers), CalcLexer.MINUS(_)) =>
          s"list minus ${numbers.map(_.value).mkString(",")}"
        },
        { case (CalcLexer.TIMES(_), CalcLexer.NUMBER.Option(number), CalcLexer.PLUS(_)) =>
          s"option plus ${number.fold("none")(_.value.toString)}"
        },
        { case (CalcLexer.TIMES(_), CalcLexer.NUMBER.Option(number), CalcLexer.MINUS(_)) =>
          s"option minus ${number.fold("none")(_.value.toString)}"
        },
        { case (CalcLexer.DIVIDE(_), CalcLexer.NUMBER.SeparatedBy[CalcLexer.COMMA](items), CalcLexer.PLUS(_)) =>
          s"separated plus ${items.size}"
        },
        { case (CalcLexer.DIVIDE(_), CalcLexer.NUMBER.SeparatedBy[CalcLexer.COMMA](items), CalcLexer.MINUS(_)) =>
          s"separated minus ${items.size}"
        },
        { case (CalcLexer.ID(_), CalcLexer.NUMBER.SeparatedBy[CalcLexer.PLUS](items), CalcLexer.MINUS(_)) =>
          s"separated by plus ${items.size}"
        },
      )

    def parse(input: String) = SharedExtractorsParser.parse(CalcLexer.tokenize(input).getOrThrow).toOption

    parse("1 2 +") shouldBe Some("list plus 1,2")
    parse("-") shouldBe Some("list minus ")
    parse("* +") shouldBe Some("option plus none")
    parse("* 3 -") shouldBe Some("option minus 3")
    parse("/ 1, 2 +") shouldBe Some("separated plus 3")
    parse("/ -") shouldBe Some("separated minus 0")
    parse("a 1 + 2 -") shouldBe Some("separated by plus 3")
  }

  test("a rule can be used plain, as an Option and as a List in one production") {
    object ApiParser extends Parser[CalcContext]:
      val Num = rule:
        case CalcLexer.NUMBER(n) => n.value

      val root = rule:
        case (Num(n), CalcLexer.COMMA(_), Num.Option(numOpt), CalcLexer.COMMA(_), Num.List(numList)) =>
          (n, numOpt, numList)

    ApiParser.parse(CalcLexer.tokenize("1,,").getOrThrow) should matchPattern:
      case Result.Success(_, (1, None, Nil)) =>

    ApiParser.parse(CalcLexer.tokenize("1,2,").getOrThrow) should matchPattern:
      case Result.Success(_, (1, Some(2), Nil)) =>

    ApiParser.parse(CalcLexer.tokenize("1,2,1 2 3").getOrThrow) should matchPattern:
      case Result.Success(_, (1, Some(2), List(1, 2, 3))) =>

    ApiParser.parse(CalcLexer.tokenize("1,,3").getOrThrow) should matchPattern:
      case Result.Success(_, (1, None, List(3))) =>
  }

  test("a rule can return a lexeme") {
    // a parser local to a method used to crash the compiler's -Wsafe-init checker on the lexeme's type (#605)
    object LexemeParser extends Parser[CalcContext]:
      val root = rule:
        case CalcLexer.NUMBER(n) => n

    LexemeParser.parse(CalcLexer.tokenize("42").getOrThrow).getOrThrow should matchPattern:
      case lexeme: Lexeme[?, ?] if lexeme.value == 42 && lexeme.text == "42" =>
  }

  test("a token where none can follow reports the token and the expected terminals") {
    CalcApiParser.parse(CalcLexer.tokenize("a 123 4 + 5").getOrThrow) match
      case Result.Failure(_, None, error :: Nil) =>
        error.unexpected.?>(lexeme => (lexeme.name, lexeme.value)) shouldBe (("NUMBER", 123))
        error.last shouldBe null
        error.expected shouldBe List[String | ParserError.EndOfInput](
          ParserError.EndOfInput,
          "ASSIGN",
          "DIVIDE",
          "MINUS",
          "PLUS",
          "TIMES",
          "\\(",
        )
      case _ => fail("expected a single parse error")
  }
