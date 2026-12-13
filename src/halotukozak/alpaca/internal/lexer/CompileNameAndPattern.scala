package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.alpaca.internal.ValidName
import halotukozak.regex.{Regex, RegexParseError, RegexParser, TokenMatcher}

import scala.annotation.tailrec
import scala.quoted.*

// $COVERAGE-OFF$

/** A token compiled from one lexer pattern: its name type, info and parsed regex (`None` if invalid). */
private[lexer] type CompiledPattern = (tokenType: Type[? <: ValidName], info: TokenInfo, regex: Option[Regex])

/**
 * Compiles a pattern tree into token information during macro expansion.
 *
 * Extracts the token name and regex pattern from various forms of
 * pattern matching trees in lexer definitions, handling simple patterns,
 * alternatives, and bindings.
 *
 * @tparam T the type of the pattern
 * @param pattern the pattern tree to compile
 * @return one [[CompiledPattern]] per token the pattern defines; a token with an invalid name is reported and left out
 */
private[lexer] def compileNameAndPattern[T: Type](
  using Quotes,
  Diagnostics^,
)(
  pattern: quotes.reflect.Tree,
): List[CompiledPattern] = {
  import quotes.reflect.*
  // T is Nothing exactly when compiling a `Token.Ignored` case (see the two Nothing-guarded
  // branches below); every other call site passes the token's own name as T.
  val ignored = TypeRepr.of[T] =:= TypeRepr.of[Nothing]

  // reported without aborting, like an invalid regex, so the lexer stays typed from its other cases;
  // a rule with any rejected alternative contributes no patterns at all
  def literals(alternatives: List[Tree]): List[String] =
    alternatives.partitionMap {
      case Literal(StringConstant(str)) => Right(str)
      case other => Left(other)
    } match
      case (Nil, literals) => literals
      case (nonLiterals, _) =>
        nonLiterals.foreach: alternative =>
          error(show"Each alternative of a lexer rule must be a regex string literal", alternative.pos)
        Nil

  def token(name: String, patterns: List[String], pos: Position): List[CompiledPattern] =
    ValidName(name, pos).map(tokenInfo(_, patterns, ignored, pos)).toList

  @tailrec def loop(tpe: TypeRepr, pattern: Tree): List[CompiledPattern] = (tpe, pattern) match {
    // case x @ "regex" => Token[x.type]
    case (TermRef(_, name), Bind(bind, Literal(StringConstant(regex)))) if name == bind =>
      token(regex, regex :: Nil, pattern.pos)
    // case x @ ("regex" | "regex2") => Token[x.type]
    case (TermRef(_, name), Bind(bind, Alternatives(alternatives))) if name == bind =>
      literals(alternatives).flatMap(str => token(str, str :: Nil, pattern.pos))
    // case x @ <?> => Token[<?>]
    case (tpe, Bind(_, tree)) =>
      loop(tpe, tree)
    // case x : "regex" => Token.Ignored
    case (tpe, Literal(StringConstant(str))) if tpe =:= TypeRepr.of[Nothing] =>
      token(str, str :: Nil, pattern.pos)
    // case x : ("regex" | "regex2") => Token.Ignored
    case (tpe, Alternatives(alternatives)) if tpe =:= TypeRepr.of[Nothing] =>
      literals(alternatives).flatMap(str => token(str, str :: Nil, pattern.pos))
    // case x : "regex" => Token["name"]
    case (ConstantType(StringConstant(name)), Literal(StringConstant(regex))) =>
      token(name, regex :: Nil, pattern.pos)
    // case x : ("regex" | "regex2") => Token["name"]
    case (ConstantType(StringConstant(str)), Alternatives(alternatives)) =>
      val patterns = literals(alternatives)
      // Alternatives are merged into a single regex and matched via longest-match, not
      // priority order, so unlike cross-case shadowing (createLexer.scala) there's no "earlier wins"
      // relationship to check here: one alternative being a prefix of another (e.g. ">" and ">=")
      // is normal and both remain reachable.
      if patterns.isEmpty then Nil else token(str, patterns, pattern.pos)
    case (_, Literal(StringConstant(_)) | Alternatives(_)) =>
      error(
        show"""A token name must be a string literal, as in `Token["NAME"]`, or the type of the bound match, as in `case x @ "regex" => Token[x.type]`""",
        pattern.pos,
      )
    case _ =>
      error(
        show"""A lexer rule must match a regex string literal or alternatives of them, as in `case "[0-9]+"` or `case "a" | "b"`""",
        pattern.pos,
      )
  }

  loop(TypeRepr.of[T], pattern)
}

/**
 * Creates a TokenInfo expression from a name and the alternatives of its regex pattern.
 *
 * This constructs an expression that will
 * create a TokenInfo at runtime. An invalid pattern is reported as an error without aborting,
 * so the lexer is still typed from all of its cases.
 *
 * @param name the token name, already validated
 * @param alternatives the regex patterns, joined with `|` into the token's pattern
 * @param ignored whether matches of this token are dropped from the lexeme stream
 * @param quotes the Quotes instance
 * @return a TokenInfo expression, together with the pattern's already-parsed [[Regex]] so
 *         callers don't have to parse it again, or `None` if the pattern is invalid
 */
private def tokenInfo(using
  Quotes,
  Diagnostics^,
)(
  name: ValidName,
  alternatives: List[String],
  ignored: Boolean,
  pos: quotes.reflect.Position,
): CompiledPattern = {
  import quotes.reflect.*
  val pattern = alternatives.mkString("|")
  def reportInvalid[T: Default](err: RegexParseError): T =
    error(show"""Invalid regex pattern for token "${Printable(name)}": $err""", pos)

  extension [L, R](either: Either[L, R]) def onLeft(op: L => Unit): either.type = either.tap(_.left.foreach(op))

  val hasValidAlternatives = alternatives match
    case _ :: Nil => true
    case alternatives =>
      // a strict List, so that every invalid alternative is reported before `forall` stops at the first
      val parsed = for alternative <- alternatives yield RegexParser.parse(alternative).onLeft(reportInvalid)
      parsed.forall(_.isRight)

  val regex: Option[Regex] = if hasValidAlternatives then
    RegexParser
      .parse(pattern)
      .onLeft(reportInvalid)
      .toOption
      .filter: regex =>
        if regex.nullable then
          error(
            //format: off
            show"""Token "${Printable(name)}" can match the empty string ("${Printable(pattern)}"); a token must consume at least one character""",
            //format: on
            pos,
          )
        // the lexer matches each token at the start of the rest of the input, so `^` would hold at every token
        else if regex.hasStartAnchor then
          error(
            //format: off
            show"""Token "${Printable(name)}" uses a start-of-input anchor `^`/`\\A` ("${Printable(pattern)}"), which a token pattern can't: each token is matched where the previous one ended""",
            //format: on
            pos,
          )
        else
          TokenMatcher.unsupportedConstructs(regex) match
            case unsupported :: _ =>
              error(
                //format: off
                show"""Token "${Printable(name)}" uses ${unsupported.construct.showRaw} ("${Printable(pattern)}"), which a token pattern can't: a token only sees the text it matches""",
                //format: on
                pos,
              )
            case Nil => true
  else None

  (
    tokenType = ConstantType(StringConstant(name)).asType.asInstanceOf[Type[? <: ValidName]],
    info = TokenInfo(Printable(name), TokenInfo.nextRegexGroupName(), Printable(pattern), ignored),
    regex = regex,
  )
}

// $COVERAGE-ON$
