// recall-scenario: sealed-override
package core

sealed class Result {
    abstract fun isOk(): Boolean

    class Ok : Result() {
        override fun isOk(): Boolean = true
    }

    class Failed : Result() {
        override fun isOk(): Boolean = false
    }
}
