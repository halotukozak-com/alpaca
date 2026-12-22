package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.{getOrNull, Maybe}

/**
 * Where the `parser` macro writes its debug files (productions, parse and action tables, conflict resolutions)
 * during compilation, read from the `ALPACA_DEBUG_DIR` environment variable.
 *
 * @param debugDirectory directory for debug output files; `null` writes nothing
 */
private[internal] final case class DebugSettings(
  debugDirectory: Maybe[String],
)

private[internal] object DebugSettings:
  private final val DirectoryEnvVar = "ALPACA_DEBUG_DIR"

  val default: DebugSettings = DebugSettings(
    debugDirectory = null,
  )

  // $COVERAGE-OFF$
  // Read from an env var rather than -Xmacro-settings/CompilationInfo.XmacroSettings:
  // that API is @experimental, and being @experimental is contagious to every caller of
  // the lexer/parser macros -- forcing consumers of this library onto -experimental too.
  given DebugSettings = DebugSettings(
    debugDirectory = sys.env.getOrNull(DirectoryEnvVar),
  )
// $COVERAGE-ON$
