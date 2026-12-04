package server

import lib.Marker

@Marker("smoke")
class Annotated {
    fun describe(): String = "annotated:" + javaClass.getAnnotation(Marker::class.java).value
}
