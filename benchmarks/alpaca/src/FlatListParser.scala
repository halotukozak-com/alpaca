package bench.alpaca

import halotukozak.alpaca.{lexer, Parser, Token}

val FlatListLexer = lexer {
  case "\\s+" => Token.Ignored
  case "a" => Token["a"]
}

object FlatListParser extends Parser:
  val root: Rule[List[Any]] = rule:
    case FlatListLexer.a.List(items) => items
