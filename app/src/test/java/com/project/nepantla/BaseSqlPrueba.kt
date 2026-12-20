package com.project.nepantla

import java.sql.Connection
import java.sql.DriverManager

// SQLite por JDBC (sqlite-jdbc) en memoria: el mismo SQL que en el teléfono, en la PC
class BaseSqlPrueba : BaseSql, AutoCloseable {
    private val c: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    private var profundidad = 0

    override fun ejecutar(sql: String, vararg args: Any?) {
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.execute()
        }
    }

    override fun consultar(sql: String, vararg args: Any?): List<List<Any?>> =
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { r ->
                val n = r.metaData.columnCount
                val filas = mutableListOf<List<Any?>>()
                while (r.next()) filas += (1..n).map { i ->
                    when (val v = r.getObject(i)) { is Int -> v.toLong(); is Float -> v.toDouble(); else -> v }
                }
                filas
            }
        }

    // Anidadas como en Android: solo la más externa confirma o deshace
    override fun <T> transaccion(bloque: () -> T): T {
        if (profundidad++ == 0) c.autoCommit = false
        try {
            val r = bloque()
            if (profundidad == 1) c.commit()
            return r
        } catch (e: Throwable) {
            if (profundidad == 1) c.rollback()
            throw e
        } finally {
            if (--profundidad == 0) c.autoCommit = true
        }
    }

    override fun close() = c.close()
}
