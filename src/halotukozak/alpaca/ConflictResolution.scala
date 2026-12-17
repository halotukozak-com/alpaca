package halotukozak
package alpaca

import language.experimental.captureChecking
import language.experimental.separationChecking

/**
 * Type representing conflict resolution rules for the parser.
 *
 * Conflict resolutions are used to resolve shift/reduce and reduce/reduce conflicts
 * in the parsing table by specifying precedence relationships between productions
 * and tokens.
 */
opaque type ConflictResolution = Null
