//> using scala 2.13
//> using dep com.typesafe::mima-core:1.2.1

// Binary-compatibility check between a released artifact and the current
// build, via MiMa's core API (there is no scala-cli MiMa plugin).
//
// Usage: scala-cli run .mima/bin-compat-check.scala -- <oldJar> <newJar> <sharedClasspath>
//   oldJar          the previously released library JAR
//   newJar          the freshly built library JAR (scala-cli package --library)
//   sharedClasspath pathSeparator-joined dependency classpath (scala3-library, deps, …)
//
// *Backward* compatibility (can code compiled against oldJar still link
// against newJar) is the SemVer contract a same-major release makes. *Forward*
// problems (code compiled against newJar doesn't link against oldJar) are the
// API added since oldJar: compatible, but too much for a patch release.
//
// Exit code: 0 compatible, 2 incompatible, 3 compatible with new API, anything
// else = the check failed to run.

import java.io.File
import com.typesafe.tools.mima.lib.MiMaLib
import com.typesafe.tools.mima.core.Problem

object BinCompatCheck {
  def main(args: Array[String]): Unit = {
    val Array(oldJar, newJar, sharedCp) = args
    // MiMa silently treats a missing JAR as empty.
    for (jar <- List(oldJar, newJar))
      require(new File(jar).isFile, s"not a file: $jar")
    val classpath = sharedCp
      .split(File.pathSeparator)
      .iterator
      .filter(_.nonEmpty)
      .map(new File(_))
      .toList

    def problems(prev: String, curr: String): List[Problem] =
      new MiMaLib(classpath).collectProblems(new File(prev), new File(curr), Nil)

    val backward = problems(oldJar, newJar)
    val forward = problems(newJar, oldJar)

    def report(label: String, ps: List[Problem]): Unit =
      if (ps.isEmpty) println(s"[mima] $label: OK")
      else {
        println(s"[mima] $label: ${ps.size} problem(s)")
        ps.foreach(p => println(s"  - ${p.description("current")}"))
      }

    report("backward (code built against the release vs the new JAR)", backward)
    report("forward  (new API vs the release — expected to list additions)", forward)

    if (backward.nonEmpty) sys.exit(2)
    if (forward.nonEmpty) sys.exit(3)
  }
}
