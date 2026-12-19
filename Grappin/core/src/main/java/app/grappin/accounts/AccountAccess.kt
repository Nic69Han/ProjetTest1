package app.grappin.accounts

/** What the site modules may ask about signed-in sites (kept free of Android classes so the modules stay unit-testable). */
interface AccountAccess {
    /** True when cookies are stored for the site [host] belongs to. */
    fun hasAccount(host: String): Boolean
    /** The value of the cookie [name] a request to [host] would carry, or null. */
    fun cookieValue(host: String, name: String): String?
}
