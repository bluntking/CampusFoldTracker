package android.net

import android.os.Parcel

/**
 * Minimal JVM test Uri implementation (Android's Uri() constructor is package-private).
 */
class FakeTestUri(private val pathStr: String) : Uri() {
    override fun isHierarchical(): Boolean = true
    override fun isRelative(): Boolean = false
    override fun getScheme(): String = "file"
    override fun getSchemeSpecificPart(): String = pathStr
    override fun getEncodedSchemeSpecificPart(): String = pathStr
    override fun getAuthority(): String? = null
    override fun getEncodedAuthority(): String? = null
    override fun getUserInfo(): String? = null
    override fun getEncodedUserInfo(): String? = null
    override fun getHost(): String? = null
    override fun getPort(): Int = -1
    override fun getPath(): String = pathStr
    override fun getEncodedPath(): String = pathStr
    override fun getQuery(): String? = null
    override fun getEncodedQuery(): String? = null
    override fun getFragment(): String? = null
    override fun getEncodedFragment(): String? = null
    override fun getPathSegments(): List<String> = listOf(pathStr)
    override fun getLastPathSegment(): String = pathStr
    override fun toString(): String = "file://$pathStr"
    override fun buildUpon(): Builder = throw UnsupportedOperationException("Not needed in unit test")
    override fun compareTo(other: Uri): Int = toString().compareTo(other.toString())
    override fun describeContents(): Int = 0
    override fun writeToParcel(dest: Parcel, flags: Int) {}
}
