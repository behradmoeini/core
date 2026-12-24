package com.maxrave.data.io

import platform.Foundation.NSLocale
import platform.Foundation.countryCode
import platform.Foundation.currentLocale

actual fun deviceCountry(): String? = NSLocale.currentLocale.countryCode?.takeIf { it.length == 2 }
