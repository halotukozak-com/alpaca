package halotukozak
package alpaca

// capture checking is off here: a local reach capability `elements*` leaks into the capture scope of `Resolutions`
//   https://github.com/halotukozak-com/alpaca/issues/871

import halotukozak.alpaca.internal.*

import scala.annotation.unused

/**
 * How the parser `ParserType` resolves the conflicts in its grammar. Provide one as a `given` next to the parser object (before or
 * after it) or as the object's last member, built with [[Resolutions]]:
 * {{{
 * given Resolutions[CalcParser.type] = Resolutions(
 *   production.plus.before(CalcLexer.PLUS), // + is left-associative
 * )
 * }}}
 *
 * @tparam ParserType the parser's singleton type
 */
opaque type Resolutions[ParserType <: parser.Parser[?]] = Null

object Resolutions:

  /**
   * Collects the conflict resolutions for the parser `ParserType`, each written with `before` or `after` (see [[Resolutions]]).
   *
   * This is compile-time only: the parser's macro reads the call, which evaluates to nothing.
   *
   * @param elements the resolutions; inside them, `production.<name>` refers to `ParserType`'s named productions
   */
  inline def apply[ParserType <: parser.Parser[?]](
    @unused inline elements: (ResolutionScope[ParserType] ?=> ConflictResolution)*,
  ): Resolutions[ParserType] =
    null
