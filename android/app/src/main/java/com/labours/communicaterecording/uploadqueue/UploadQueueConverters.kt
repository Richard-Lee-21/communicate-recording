package com.labours.communicaterecording.uploadqueue

import androidx.room.TypeConverter

class UploadQueueConverters {
    @TypeConverter
    fun fromStatus(status: UploadTaskStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): UploadTaskStatus = UploadTaskStatus.valueOf(value)
}
