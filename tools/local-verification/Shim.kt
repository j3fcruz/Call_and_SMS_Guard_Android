package org.junit

@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class Test
@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class After
@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class Before

object Assert {
    @JvmStatic fun fail(m: String?) { throw AssertionError(m) }
    @JvmStatic fun assertTrue(c: Boolean) { if (!c) fail(null) }
    @JvmStatic fun assertTrue(m: String?, c: Boolean) { if (!c) fail(m) }
    @JvmStatic fun assertFalse(c: Boolean) { if (c) fail(null) }
    @JvmStatic fun assertFalse(m: String?, c: Boolean) { if (c) fail(m) }
    @JvmStatic fun assertNull(o: Any?) { if (o != null) fail("expected null but was <$o>") }
    @JvmStatic fun assertNull(m: String?, o: Any?) { if (o != null) fail(m) }
    @JvmStatic fun assertNotNull(o: Any?) { if (o == null) fail("expected not null") }
    @JvmStatic fun assertNotNull(m: String?, o: Any?) { if (o == null) fail(m) }
    @JvmStatic fun assertEquals(e: Any?, a: Any?) = assertEquals(null as String?, e, a)
    @JvmStatic fun assertEquals(m: String?, e: Any?, a: Any?) {
        if (e != a) fail((if (m == null) "" else "$m: ") + "expected:<$e> but was:<$a>")
    }
    @JvmStatic fun assertEquals(e: Long, a: Long) { if (e != a) fail("expected:<$e> but was:<$a>") }
    @JvmStatic fun assertEquals(m: String?, e: Long, a: Long) { if (e != a) fail("$m: expected:<$e> but was:<$a>") }
    @JvmStatic fun assertArrayEquals(e: ByteArray, a: ByteArray) { if (!e.contentEquals(a)) fail("arrays differ") }
}
