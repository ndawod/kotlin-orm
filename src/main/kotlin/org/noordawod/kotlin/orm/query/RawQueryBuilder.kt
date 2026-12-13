/*
 * The MIT License
 *
 * Copyright 2022 Noor Dawod. All rights reserved.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to do
 * so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
 * IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN
 * CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

@file:Suppress("unused", "MemberVisibilityCanBePrivate", "DataClassContainsFunctions")

package org.noordawod.kotlin.orm.query

import org.noordawod.kotlin.core.extension.mutableListWith

/**
 * A helper class that facilitates building a raw query.
 *
 * When building a raw query, there are few components that can change as one proceeds to build
 * the query:
 *
 * - The main entities to return (result): these appear after the initial SELECT statement.
 * - The joins: these appear after the list of entities to return.
 * - The where clause: appears after the joins.
 * - order, limits: appear at the end.
 *
 * @param op the logical operator between WHERE conditions
 * @param fieldSeparator the character is used to escape table and entity names
 * @param initialCapacity initial capacity of internal lists
 */
@Suppress("TooManyFunctions")
class RawQueryBuilder(
  val op: LogicalOp,
  val fieldSeparator: Char,
  initialCapacity: Int,
) {
  /**
   * Returns a new [RawQueryBuilder] instance with a default initial capacity.
   *
   * @param fieldSeparator the character is used to escape table and entity names
   */
  constructor(
    op: LogicalOp,
    fieldSeparator: Char,
  ) : this(
    op = op,
    fieldSeparator = fieldSeparator,
    initialCapacity = INITIAL_CAPACITY,
  )

  private val tables = LinkedHashSet<TableSpecification>(initialCapacity)
  private val entities = LinkedHashSet<String>(initialCapacity)
  private val joins = LinkedHashSet<String>(initialCapacity)
  private val conditions = LinkedHashSet<Condition>(initialCapacity)

  private var limitInternal: Int = -1
  private var offsetInternal: Long = -1L
  private var groupByInternal: String? = null
  private var orderByValuesInternal = mutableListWith<Pair<EntityValue, RowOrder>>(initialCapacity)
  private var orderByInternal = mutableListWith<Pair<String, RowOrder>>(initialCapacity)

  @Suppress(
    "NestedBlockDepth",
    "ComplexFunction",
    "CyclomaticComplexMethod",
    "LongMethod",
  )
  override fun toString(): String {
    val result = StringBuilder(MINIMUM_BLOCK_SIZE)

    result.append("SELECT ")
    result.append(entities.joinToString(separator = ","))
    result.append(" FROM ")

    tables.forEach {
      result.append(it.toString(::escape))
    }

    joins.forEach {
      result.append(" $it")
    }

    if (conditions.isNotEmpty()) {
      val where = StringBuilder(MINIMUM_BLOCK_SIZE)

      for (condition in conditions) {
        if (!condition.isValid) {
          continue
        }

        if (where.isNotEmpty()) {
          where.append(" $op ")
        }

        if (condition.parenthesized || null == condition.op || op == condition.op) {
          where.append("$condition")
        } else {
          where.append("($condition)")
        }
      }

      if (where.isNotEmpty()) {
        result.append(" WHERE ($where)")
      }
    }

    if (!groupByInternal.isNullOrEmpty()) {
      result.append(" GROUP BY $groupByInternal")
    }

    val hasOrderByValue = orderByValuesInternal.isNotEmpty()
    val hasOrderBy = orderByInternal.isNotEmpty()

    @Suppress("AssignedValueIsNeverRead")
    if (hasOrderByValue || hasOrderBy) {
      result.append(" ORDER BY")
      var orderSeparator = ""

      if (hasOrderByValue) {
        orderSeparator = result.appendOrderBy(
          list = orderByValuesInternal,
          initialSeparator = orderSeparator,
        )
      }

      if (hasOrderBy) {
        orderSeparator = result.appendOrderBy(
          list = orderByInternal,
          initialSeparator = orderSeparator,
        )
      }
    }

    if (0 < limitInternal) {
      result.append(" LIMIT $limitInternal")
      if (0L < offsetInternal) {
        result.append(" OFFSET $offsetInternal")
      }
    }

    return result.toString()
  }

  /**
   * Adds a new affected table to the query.
   *
   * @param table table specification
   */
  fun table(table: TableSpecification): RawQueryBuilder {
    tables.add(table)

    return this
  }

  /**
   * Adds a new entity to fetch.
   *
   * @param entity exact name of the entity to fetch, including any table name or alias
   */
  fun select(entity: String): RawQueryBuilder {
    entities.add(entity)

    return this
  }

  /**
   * Adds a new entity prefixed by the specified table to fetch.
   *
   * @param table table specification
   * @param entity the entity name to fetch, without a table name or alias
   */
  fun select(
    table: TableSpecification,
    entity: String,
  ): RawQueryBuilder {
    select(table.prefix(entity, ::escape))

    return table(table)
  }

  /**
   * Adds all entities inside the specified table to fetch.
   *
   * @param table table specification
   */
  fun selectAll(table: TableSpecification): RawQueryBuilder {
    select(table.prefix("*", ::escape))

    return table(table)
  }

  /**
   * Adds a LEFT JOIN to this query between two tables.
   *
   * @param table the first table
   * @param on the other table to join
   */
  fun leftJoin(
    table: JoinSpecification,
    on: JoinSpecification,
  ): RawQueryBuilder = leftJoin(table to on)

  /**
   * Adds a LEFT JOIN to this query between a few tables.
   *
   * @param table the first table
   * @param on the other tables to join
   * @param op the logical operation between all other tables, defaults to [AND][LogicalOp.AND]
   */
  fun leftJoin(
    table: JoinSpecification,
    on: Iterable<JoinPair>,
    op: LogicalOp = LogicalOp.AND,
  ): RawQueryBuilder {
    joinInternal(
      type = "LEFT ",
      on = table to on,
      op = op,
    )

    return this
  }

  /**
   * Adds a LEFT JOIN to this query between two tables.
   *
   * @param on tables to join
   */
  fun leftJoin(on: JoinPair): RawQueryBuilder = leftJoin(listOf(on))

  /**
   * Adds a LEFT JOIN to this query between multiple tables.
   *
   * @param on collection of join details
   */
  fun leftJoin(on: Collection<JoinPair>): RawQueryBuilder {
    joinInternal(
      type = "LEFT ",
      on = on,
    )

    return this
  }

  /**
   * Adds an INNER JOIN to this query between two tables.
   *
   * @param table the first table
   * @param on the other table to join
   */
  fun innerJoin(
    table: JoinSpecification,
    on: JoinSpecification,
  ): RawQueryBuilder = innerJoin(table to on)

  /**
   * Adds an INNER JOIN to this query between a few tables.
   *
   * @param table the first table
   * @param on the other tables to join
   * @param op the logical operation between all other tables, defaults to [AND][LogicalOp.AND]
   */
  fun innerJoin(
    table: JoinSpecification,
    on: Iterable<JoinPair>,
    op: LogicalOp = LogicalOp.AND,
  ): RawQueryBuilder {
    joinInternal(
      type = "INNER ",
      on = table to on,
      op = op,
    )

    return this
  }

  /**
   * Adds an INNER JOIN to this query between two tables.
   *
   * @param on tables to join
   */
  fun innerJoin(on: JoinPair): RawQueryBuilder = innerJoin(listOf(on))

  /**
   * Adds an INNER JOIN to this query between multiple tables.
   *
   * @param on collection of join details
   */
  fun innerJoin(on: Collection<JoinPair>): RawQueryBuilder {
    joinInternal(
      type = "INNER ",
      on = on,
    )

    return this
  }

  /**
   * Adds a RIGHT JOIN to this query between two tables.
   *
   * @param table the first table
   * @param on the other table to join
   */
  fun rightJoin(
    table: JoinSpecification,
    on: JoinSpecification,
  ): RawQueryBuilder = rightJoin(table to on)

  /**
   * Adds a RIGHT JOIN to this query between a few tables.
   *
   * @param table the first table
   * @param on the other tables to join
   * @param op the logical operation between all other tables, defaults to [AND][LogicalOp.AND]
   */
  fun rightJoin(
    table: JoinSpecification,
    on: Iterable<JoinPair>,
    op: LogicalOp = LogicalOp.AND,
  ): RawQueryBuilder {
    joinInternal(
      type = "RIGHT ",
      on = table to on,
      op = op,
    )

    return this
  }

  /**
   * Adds a RIGHT JOIN to this query between two tables.
   *
   * @param on tables to join
   */
  fun rightJoin(on: JoinPair): RawQueryBuilder = rightJoin(listOf(on))

  /**
   * Adds a RIGHT JOIN to this query between multiple tables.
   *
   * @param on collection of join details
   */
  fun rightJoin(on: Collection<JoinPair>): RawQueryBuilder {
    joinInternal(
      type = "RIGHT ",
      on = on,
    )

    return this
  }

  /**
   * Adds a new condition to the WHERE part.
   *
   * @param condition condition to add
   */
  fun where(condition: Condition): RawQueryBuilder {
    conditions.add(condition)

    return this
  }

  /**
   * Imposes a limit on how many rows should be returned.
   *
   * @param capacity maximum number of rows to return
   * @param offset position at which to return the rows
   */
  fun limit(
    capacity: Int,
    offset: Long = 0L,
  ): RawQueryBuilder {
    limitInternal = if (0 < capacity) capacity else -1

    return offset(offset)
  }

  /**
   * Imposes a limit on how many rows should be returned by using a page number.
   *
   * Note: Minimum page number is 1.
   *
   * @param capacity maximum number of rows to return
   * @param page the page number at which to return the rows
   */
  fun page(
    capacity: Int,
    page: Long = 1L,
  ): RawQueryBuilder {
    limitInternal = if (0 < capacity) capacity else -1

    return offset(if (0L < page) capacity.times(page - 1L) else 0L)
  }

  /**
   * Imposes a limit on how many rows should be returned.
   *
   * @param offset position at which to return the rows
   */
  fun offset(offset: Long = 0L): RawQueryBuilder {
    offsetInternal = if (-1L < offset) offset else -1L

    return this
  }

  /**
   * Groups the rows using a raw clause.
   *
   * @param clause the raw group by clause
   */
  fun groupBy(clause: String): RawQueryBuilder {
    groupByInternal = clause

    return this
  }

  /**
   * Groups the rows by a specific table and entity.
   *
   * @param table the table specification to group by
   * @param entity the entity name within [table] to group by
   */
  fun groupBy(
    table: TableSpecification,
    entity: String,
  ): RawQueryBuilder {
    groupByInternal = table.prefix(entity, ::escape)

    return this
  }

  /**
   * Groups the rows by a table's primary key.
   *
   * @param join the table specification along with its primary key
   */
  fun groupBy(join: JoinSpecification): RawQueryBuilder = groupBy(
    table = join.table,
    entity = join.key,
  )

  /**
   * Orders the rows using a raw clause.
   *
   * Call multiple times to order by many clauses.
   *
   * @param clause the raw order by clause
   * @param order the order of the rows
   */
  fun orderBy(
    clause: String,
    order: RowOrder,
  ): RawQueryBuilder {
    orderByInternal.add(clause to order)

    return this
  }

  /**
   * Orders the rows by a specific table and entity.
   *
   * @param table the table specification to order by
   * @param entity the entity name within [table] to order by
   * @param order the order of the rows
   */
  fun orderBy(
    table: TableSpecification,
    entity: String,
    order: RowOrder,
  ): RawQueryBuilder = orderBy(
    clause = table.prefix(entity, ::escape),
    order = order,
  )

  /**
   * Orders the rows by a specific table and entity.
   *
   * @param join the table specification along with its primary key
   * @param order the order of the rows
   */
  fun orderBy(
    join: JoinSpecification,
    order: RowOrder,
  ): RawQueryBuilder = orderBy(
    table = join.table,
    entity = join.key,
    order = order,
  )

  /**
   * Orders the rows by a field value.
   *
   * A word about the ordering of field values:
   *
   * A database engine evaluates `column=value` as `1` for a match, `0` for
   * a non-match, or `NULL` if the column is `NULL`.
   *
   * Sp, passing [RowOrder.DESC] puts the `1`s at the top – which is normally what one
   * wants.
   *
   * @param entityValue the field and value details
   * @param order the order of the matched rows (first if [RowOrder.ASC], last otherwise)
   */
  fun orderBy(
    entityValue: EntityValue,
    order: RowOrder,
  ): RawQueryBuilder {
    // We reverse the order because "name = value" evaluates to 1, while "name != value"
    // evaluates to 0, so we want the 1's to be first
    orderByValuesInternal.add(entityValue to order)

    return this
  }

  /**
   * Orders the rows by a field value.
   *
   * @param entity the entity name, escaped
   * @param value the entity value, escaped
   * @param order the order of the matched rows (first if [RowOrder.ASC], last otherwise)
   */
  fun orderBy(
    entity: String,
    value: Any,
    order: RowOrder,
  ): RawQueryBuilder = orderBy(
    entityValue = EntityValue(entity, value),
    order = order,
  )

  /**
   * Escapes an entity using the defined [field separator][fieldSeparator].
   */
  fun escape(entity: String) = if ("*" == entity) {
    entity
  } else {
    "$fieldSeparator$entity$fieldSeparator"
  }

  private fun joinInternal(
    type: String,
    on: Collection<JoinPair>,
  ) {
    on.forEach { join ->
      joins.add("${type}JOIN ${join.first.table.toString(::escape)} ON ${join.stringify()}")
    }
  }

  private fun joinInternal(
    type: String,
    on: JoinPairs,
    op: LogicalOp,
  ) {
    val buffer = StringBuilder(MINIMUM_BLOCK_SIZE)
    var operator = "ON"

    buffer.append("${type}JOIN ${on.first.table.toString(::escape)}")

    on.second.forEach { table ->
      buffer.append(" $operator ${table.stringify()}")
      operator = "$op"
    }

    joins.add("$buffer")
  }

  private fun JoinPair.stringify(): String = "${first.prefix(::escape)}=${second.prefix(::escape)}"

  private fun StringBuilder.appendOrderBy(
    list: Iterable<Pair<*, RowOrder>>,
    initialSeparator: String,
  ): String {
    var orderSeparator = initialSeparator

    for ((first, second) in list) {
      append("$orderSeparator $first $second")
      orderSeparator = ","
    }

    return orderSeparator
  }

  /**
   * Static functions, constants and other values.
   */
  companion object {
    /**
     * Default initial capacity of internal lists.
     */
    const val INITIAL_CAPACITY: Int = 10

    /**
     * Minimum size of a block of memory.
     */
    const val MINIMUM_BLOCK_SIZE: Int = 512
  }
}
