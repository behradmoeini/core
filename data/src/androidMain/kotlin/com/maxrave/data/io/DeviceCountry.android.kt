package com.maxrave.data.io

import java.util.Locale

actual fun deviceCountry(): String? = Locale.getDefault().country.takeIf { it.length == 2 }
