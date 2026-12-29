package vn.thu.am;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Ghi mảng mẫu float[] 16 kHz mono ra file WAV PCM16 để phát lại từng câu trong bài học.
 */
public class WavUtil {
    public static boolean saveFloatPcmToWav(float[] samples, int sampleRate, File outFile) {
        if (samples == null || samples.length == 0 || outFile == null) return false;
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }

        int numSamples = samples.length;
        int dataBytes = numSamples * 2;
        int totalSize = 36 + dataBytes;

        byte[] header = new byte[44];
        writeAscii(header, 0, "RIFF");
        writeIntLE(header, 4, totalSize);
        writeAscii(header, 8, "WAVE");
        writeAscii(header, 12, "fmt ");
        writeIntLE(header, 16, 16); // PCM chunk size
        writeShortLE(header, 20, (short) 1); // PCM format
        writeShortLE(header, 22, (short) 1); // mono
        writeIntLE(header, 24, sampleRate);
        writeIntLE(header, 28, sampleRate * 2); // byte rate
        writeShortLE(header, 32, (short) 2); // block align
        writeShortLE(header, 34, (short) 16); // bits per sample
        writeAscii(header, 36, "data");
        writeIntLE(header, 40, dataBytes);

        byte[] pcm = new byte[dataBytes];
        for (int i = 0; i < numSamples; i++) {
            float v = samples[i];
            if (v > 1f) v = 1f;
            if (v < -1f) v = -1f;
            short s = (short) Math.round(v * 32767f);
            pcm[i * 2] = (byte) (s & 0xFF);
            pcm[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }

        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(header);
            fos.write(pcm);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void writeAscii(byte[] b, int offset, String s) {
        for (int i = 0; i < s.length(); i++) {
            b[offset + i] = (byte) s.charAt(i);
        }
    }

    private static void writeIntLE(byte[] b, int offset, int v) {
        b[offset] = (byte) (v & 0xFF);
        b[offset + 1] = (byte) ((v >> 8) & 0xFF);
        b[offset + 2] = (byte) ((v >> 16) & 0xFF);
        b[offset + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void writeShortLE(byte[] b, int offset, short v) {
        b[offset] = (byte) (v & 0xFF);
        b[offset + 1] = (byte) ((v >> 8) & 0xFF);
    }
}
