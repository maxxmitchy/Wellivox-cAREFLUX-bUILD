package com.example.data

import androidx.room.TypeConverter
import com.example.data.triage.TriageDisposition

class Converters {
    @TypeConverter
    fun fromTriageDisposition(disposition: TriageDisposition?): String? {
        return disposition?.name
    }

    @TypeConverter
    fun toTriageDisposition(disposition: String?): TriageDisposition? {
        return disposition?.let {
            try {
                TriageDisposition.valueOf(it)
            } catch (_: Exception) {
                null
            }
        }
    }
}
