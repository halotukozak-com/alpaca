package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import java.io.{BufferedWriter, FileWriter}
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

private[internal] object logger:
  def toFile(path: String, replace: Boolean)(content: => Shown)(using debugSettings: DebugSettings): Unit =
    val dir = debugSettings.debugDirectory
    if dir != null then
      val file = Path.of(dir).resolve(path)
      if replace then this.replace(file)(content) else this.append(file)(content)

  private val writerCache = new ConcurrentHashMap[Path, BufferedWriter]

  def append(path: Path)(content: Shown): Unit = writerCache.compute(
    path,
    (p, existing) => (if existing == null then createWriter(p, false) else existing).tap(_.write(content)),
  ): Unit

  def replace(path: Path)(content: Shown): Unit = writerCache
    .compute(
      path,
      (p, existing) =>
        if existing != null then existing.close()
        createWriter(p, true).tap(_.write(content)),
    ): Unit

  private def createWriter(path: Path, replace: Boolean): BufferedWriter =
    // not `Files.createDirectories`: under scoverage the array of its empty varargs does not pass the checker
    // TODO: call it again once https://github.com/scala/scala3/issues/27819 is fixed
    path.toFile.getAbsoluteFile.nn.getParentFile.nn.mkdirs(): Unit
    new BufferedWriter(new FileWriter(path.toFile, !replace))
