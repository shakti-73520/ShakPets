/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.app.Application
import com.example.data.PetPreferences
import com.example.pet.pack.PackPower
import com.example.pet.pack.PetPacks
import com.example.pet.pack.PetStore

class PetCompanionApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PetPreferences.init(this)
        PetPacks.init(this)
        PetStore.init(this)
        PackPower.start(this)
    }
}
