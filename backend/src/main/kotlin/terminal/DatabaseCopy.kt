package terminal

import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager

/** VACUUM INTO takes a consistent snapshot including committed WAL pages while the server is live. */
internal fun copyDatabase(source: Path, target: Path) {
    require(Files.isRegularFile(source)) { "找不到源数据库：$source" }
    val parent = target.toAbsolutePath().parent
    Files.createDirectories(parent)
    require(!Files.exists(target)) { "目标已存在：$target" }
    val temp = Files.createTempFile(parent,"terminal-copy-",".sqlite")
    try {
        DriverManager.getConnection("jdbc:sqlite:" + source.toAbsolutePath()).use { c ->
            require(c.query("SELECT COUNT(*) FROM account WHERE id=1") { it.getInt(1) }.single() == 1) { "无效的终端数据库" }
            c.createStatement().use { it.execute("PRAGMA busy_timeout=5000") }
            c.prepareStatement("VACUUM INTO ?").use { stmt ->
                stmt.setString(1,temp.toString())
                stmt.execute()
            }
        }
        DriverManager.getConnection("jdbc:sqlite:$temp").use { c ->
            check(c.query("PRAGMA integrity_check") { it.getString(1) } == listOf("ok")) { "快照完整性检查失败" }
        }
        Files.move(temp,target)
    } finally { Files.deleteIfExists(temp) }
}
