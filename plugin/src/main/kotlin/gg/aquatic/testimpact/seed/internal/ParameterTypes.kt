package gg.aquatic.testimpact.seed.internal

/** The parameter types of a method descriptor, each as written in it (`I`, `[B`, `Ljava/lang/String;`). */
internal object ParameterTypes {

    fun of(descriptor: String): List<String> {
        val types = ArrayList<String>()
        var i = descriptor.indexOf('(') + 1
        if (i == 0) return types
        while (i < descriptor.length && descriptor[i] != ')') {
            val start = i
            while (i < descriptor.length && descriptor[i] == '[') i++
            if (i < descriptor.length && descriptor[i] == 'L') {
                val end = descriptor.indexOf(';', i)
                if (end < 0) return types
                i = end
            }
            i++
            types.add(descriptor.substring(start, minOf(i, descriptor.length)))
        }
        return types
    }
}
