package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking

// separation checking is off here: the vars are in a class that does not extend `Stateful` or `Mutable`, and as a
//   `caps.Mutable` the hook that writes them needs a `^` that is rejected where the `lexer` macro inlines it
//   https://github.com/halotukozak-com/alpaca/issues/873

/**
 * The engine state of one `tokenize` call, kept out of the context so that a lexer context is just its fields: the
 * input still to be tokenized, the text the last token matched, and the lexeme it produced.
 */
private[alpaca] final class LexerState(var input: CharSequence):
  var lastRawMatched: String = ""
  var lastLexeme: Lexeme[?, ?] | Null = null
