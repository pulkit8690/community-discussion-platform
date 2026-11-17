package com.boot4.spikes;

import org.springframework.ai.transformers.TransformersEmbeddingModel;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;

/**
 * Spike 1: local ONNX all-MiniLM-L6-v2 through Spring AI, outside any Spring context.
 * Run with the API's real heap cap: java -Xmx768m ... Spike1Onnx
 * Measures JVM heap and OS working set (RSS) before load, after load, and after warm embeds.
 */
public class Spike1Onnx {

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "file:models/all-MiniLM-L6-v2/";
        System.out.printf("maxHeap=%dMB pid=%d%n", Runtime.getRuntime().maxMemory() >> 20, ProcessHandle.current().pid());
        report("before load");

        long t0 = System.nanoTime();
        TransformersEmbeddingModel model = new TransformersEmbeddingModel();
        model.setModelResource(dir + "model.onnx");
        model.setTokenizerResource(dir + "tokenizer.json");
        model.setDisableCaching(true); // the files are already local; do not copy them again
        model.afterPropertiesSet();
        System.out.printf("model load: %d ms%n", (System.nanoTime() - t0) / 1_000_000);
        report("after load");

        long t1 = System.nanoTime();
        float[] first = model.embed("how do I cache a feed");
        System.out.printf("first (cold) embed: %d ms, dims=%d%n", (System.nanoTime() - t1) / 1_000_000, first.length);

        int n = 200;
        long[] lat = new long[n];
        for (int i = 0; i < n; i++) {
            long s = System.nanoTime();
            model.embed("how do I cache a feed number " + i);
            lat[i] = (System.nanoTime() - s) / 1_000;
        }
        Arrays.sort(lat);
        System.out.printf("warm embed x%d: p50=%.1f ms p95=%.1f ms max=%.1f ms%n",
                n, lat[n / 2] / 1000.0, lat[(int) (n * 0.95)] / 1000.0, lat[n - 1] / 1000.0);
        report("after warm embeds");
        System.gc();
        Thread.sleep(500);
        report("after gc");

        float[] para = model.embed("keeping a ranked list fast with Redis and short TTLs");
        float[] other = model.embed("my sourdough starter smells like acetone");
        System.out.printf("cosine(query, paraphrase)=%.3f cosine(query, unrelated)=%.3f%n",
                cosine(first, para), cosine(first, other));
        model.close();
    }

    static void report(String label) throws Exception {
        Runtime r = Runtime.getRuntime();
        long heapMb = (r.totalMemory() - r.freeMemory()) >> 20;
        long pid = ProcessHandle.current().pid();
        Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-Command",
                "$p = Get-Process -Id " + pid + "; $p.WorkingSet64.ToString() + ' ' + $p.PeakWorkingSet64.ToString()")
                .redirectErrorStream(true).start();
        String line;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            line = br.readLine();
        }
        if (line == null || !line.trim().matches("\\d+ \\d+")) {
            throw new IllegalStateException("could not read RSS, powershell said: " + line);
        }
        String[] parts = line.trim().split(" ");
        System.out.printf("[%-18s] heapUsed=%4d MB  RSS=%5d MB  peakRSS=%5d MB%n", label, heapMb,
                Long.parseLong(parts[0]) >> 20, Long.parseLong(parts[1]) >> 20);
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
