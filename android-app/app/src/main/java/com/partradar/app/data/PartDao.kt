package com.partradar.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PartDao {
    @Query("SELECT * FROM parts ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<PartEntity>>

    @Query("SELECT * FROM parts ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<PartEntity>

    @Query("SELECT * FROM parts WHERE UPPER(supplierId) = UPPER(:supplierId) LIMIT 1")
    suspend fun findBySupplierId(supplierId: String): PartEntity?

    @Query("SELECT * FROM parts WHERE UPPER(manufacturerId) = UPPER(:manufacturerId) LIMIT 1")
    suspend fun findByManufacturerId(manufacturerId: String): PartEntity?

    @Query("SELECT * FROM parts WHERE qrRaw = :qrRaw AND qrRaw != '' LIMIT 1")
    suspend fun findByQrRaw(qrRaw: String): PartEntity?

    @Query("SELECT * FROM parts WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): PartEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(part: PartEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(parts: List<PartEntity>)

    @Update
    suspend fun update(part: PartEntity)

    @Delete
    suspend fun delete(part: PartEntity)

    @Query("UPDATE parts SET quantity = MAX(0, quantity + :delta), updatedAt = :now WHERE id = :id")
    suspend fun adjustQuantity(id: Long, delta: Int, now: Long = System.currentTimeMillis())
}
