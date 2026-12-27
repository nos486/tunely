package app.tunely.desktop

import app.tunely.mac.Helper

/** Tunely for Windows and Linux, or, when Tunely starts itself with an administrator's rights, only the part that needs those. */
fun main(args: Array<String>) {
    if (args.firstOrNull() == Helper.ARGUMENT) Helper.main(args.drop(1)) else app.tunely.mac.main(args)
}
