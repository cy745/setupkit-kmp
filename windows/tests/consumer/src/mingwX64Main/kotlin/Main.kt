import dev.nativedesktop.WindowsRuntime

fun main(args: Array<String>) {
    if (args.isNotEmpty()) println(WindowsRuntime(1, args).validating)
    else println("SetupKit linkage OK")
}
