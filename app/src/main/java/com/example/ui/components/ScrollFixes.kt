package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

/**
 * Consumes leftover vertical scroll deltas at list boundaries inside ModalBottomSheets so pulling
 * past the bottom/top does not bounce or oscillate the sheet container on edge-to-edge layouts.
 */
@Composable
fun rememberConsumeVerticalOverscrollConnection(consumeUpwardOnly: Boolean = false): NestedScrollConnection =
    remember(consumeUpwardOnly) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                return when {
                    available.y < 0f -> Offset(0f, available.y)
                    !consumeUpwardOnly && available.y > 0f -> Offset(0f, available.y)
                    else -> Offset.Zero
                }
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return when {
                    available.y < 0f -> Velocity(0f, available.y)
                    !consumeUpwardOnly && available.y > 0f -> Velocity(0f, available.y)
                    else -> Velocity.Zero
                }
            }
        }
    }
