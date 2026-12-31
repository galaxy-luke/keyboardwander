package com.keyboardwander.ipc;

import com.keyboardwander.ipc.IHandwritingCallback;

/**
 * Isolated offline handwriting recognition service (runs in android:process=":offline_ai").
 * Keeps :ime 100% physically free of ML Kit / GMS / networking dependencies.
 *
 * Stroke encoding (compact zero-overhead primitive arrays over Binder):
 *  - xs, ys: pixel coordinates flattened across all strokes
 *  - ts: monotonic timestamps (ms) matching xs/ys
 *  - strokeLens: number of points in each stroke (sum == xs.length)
 */
interface IHandwritingService {
    oneway void recognize(
        long requestId,
        in float[] xs,
        in float[] ys,
        in long[] ts,
        in int[] strokeLens,
        String preContext,
        int writingWidthPx,
        int writingHeightPx,
        IHandwritingCallback callback
    );
    oneway void checkModelReady(IHandwritingCallback callback);
    oneway void downloadModel(IHandwritingCallback callback);
    oneway void deleteModel(IHandwritingCallback callback);
    oneway void releaseModel();
}
