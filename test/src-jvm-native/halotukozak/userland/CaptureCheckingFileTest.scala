package halotukozak
package userland

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.alpaca.*
import halotukozak.alpaca.internal.lexer.LazyReader
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

private val FileLexer = lexer:
  case "[0-9]+" => Token["NUM"]
  case " " => Token.Ignored

/** Code with capture and separation checking can tokenize a file; `java.nio.file` is not available on Scala.js. */
final class CaptureCheckingFileTest extends AnyFunSuite with Matchers:
  test("a LazyReader is tokenized, and stays with its caller") {
    val path = java.nio.file.Files.createTempFile("checked", ".txt").nn
    java.nio.file.Files.writeString(path, "1 2 3")
    val reader = LazyReader.from(path)
    try FileLexer.tokenize(reader).getOrThrow should have size 3
    finally reader.close()
  }
