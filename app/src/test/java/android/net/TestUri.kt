package android.net

import android.os.Parcel

/**
 * Test-source-only Uri implementation located in package `android.net` under `src/test/java`.
 * Used exclusively in unit tests to provide valid Uri instances without relying on Android runtime.
 * Never included in production (main) source set.
 */
class TestUri(private val uriString: String) : Uri() {
    override fun toString(): String = uriString
    override fun getAuthority(): String = uriString.substringAfter("://", "").substringBefore('/')
    override fun getEncodedAuthority(): String = getAuthority()
    override fun getPath(): String = "/" + uriString.substringAfter("://", "").substringAfter('/', "")
    override fun getEncodedPath(): String = getPath()
    override fun getHost(): String = getAuthority().substringAfter('@').substringBefore(':')
    override fun getPort(): Int = -1
    override fun getUserInfo(): String? = null
    override fun getEncodedUserInfo(): String? = null
    override fun isHierarchical(): Boolean = true
    override fun isRelative(): Boolean = false
    override fun getScheme(): String = uriString.substringBefore("://", "content")
    override fun getSchemeSpecificPart(): String = uriString.substringAfter("://", uriString)
    override fun getEncodedSchemeSpecificPart(): String = getSchemeSpecificPart()
    override fun getQuery(): String? = null
    override fun getEncodedQuery(): String? = null
    override fun getFragment(): String? = null
    override fun getEncodedFragment(): String? = null
    override fun getPathSegments(): List<String> = listOf(uriString.substringAfterLast('/'))
    override fun getLastPathSegment(): String = uriString.substringAfterLast('/')
    override fun buildUpon(): Builder? = null
    override fun compareTo(other: Uri?): Int = uriString.compareTo(other?.toString() ?: "")

    override fun writeToParcel(dest: Parcel, flags: Int) {}
    override fun describeContents(): Int = 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Uri) return false
        return uriString == other.toString()
    }

    override fun hashCode(): Int = uriString.hashCode()
}
