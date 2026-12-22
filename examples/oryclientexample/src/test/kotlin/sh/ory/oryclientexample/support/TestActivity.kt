package sh.ory.oryclientexample.support

import androidx.fragment.app.FragmentActivity

/**
 * A FragmentActivity for calls that need one, made without its constructor, which needs the
 * Android runtime. [FakeOryClient] only records it.
 */
fun testActivity(): FragmentActivity {
    val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = unsafeField.get(null)
    val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
    return allocate.invoke(unsafe, FragmentActivity::class.java) as FragmentActivity
}
