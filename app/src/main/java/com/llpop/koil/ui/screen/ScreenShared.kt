package com.llpop.koil.ui.screen

import com.llpop.koil.data.oil.Provinces



// The settings page and the overview page each had a file-private copy of the same table; splitting files would collide,
// so it is extracted here and shared by both pages (contents unchanged, still Provinces.ALL).
internal val PROVINCES = Provinces.ALL
