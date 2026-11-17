import java.io.File
import java.lang.reflect.InvocationTargetException

fun collect(root: File, d: File, out: MutableList<String>) {
    for (f in d.listFiles()!!) {
        if (f.isDirectory) collect(root, f, out)
        else if (f.name.endsWith("Test.class") && !f.name.contains("$")) {
            val rel = f.relativeTo(root).path
            out.add(rel.removeSuffix(".class").replace(File.separatorChar, '.'))
        }
    }
}

fun main(args: Array<String>) {
    val dir = File(args[0])
    val names = mutableListOf<String>().also { collect(dir, dir, it) }.sorted()
    var pass = 0
    var fail = 0
    for (n in names) {
        val c = Class.forName(n)
        val ms = c.declaredMethods.sortedBy { it.name }
        for (m in ms) {
            if (m.getAnnotation(org.junit.Test::class.java) == null) continue
            val o = c.getDeclaredConstructor().newInstance()
            val t0 = System.nanoTime()
            try {
                ms.filter { it.getAnnotation(org.junit.Before::class.java) != null }.forEach { it.invoke(o) }
                try { m.invoke(o) } finally { ms.filter { it.getAnnotation(org.junit.After::class.java) != null }.forEach { it.invoke(o) } }
                pass++
                println("PASS  ${c.simpleName}.${m.name} (${(System.nanoTime() - t0) / 1_000_000} ms)")
            } catch (e: InvocationTargetException) {
                fail++
                val t = e.cause!!
                println("FAIL  ${c.simpleName}.${m.name}: $t")
                t.stackTrace.firstOrNull { it.className.startsWith("com.patronhubdevs") }?.let { println("        at $it") }
            }
        }
    }
    println("\n$pass passed, $fail failed")
    System.exit(if (fail == 0) 0 else 1)
}
