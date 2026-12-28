package app.tunely.mac

import app.tunely.data.AdSettings
import app.tunely.data.AppMode
import app.tunely.data.Store

/** Nothing saved, in Advanced, and without the ad blocker that a new install starts with: a test turns on what it is about. */
fun freshStore() {
    Store.init()
    Store.setMode(AppMode.ADVANCED)
    Store.setAds(AdSettings())
}
