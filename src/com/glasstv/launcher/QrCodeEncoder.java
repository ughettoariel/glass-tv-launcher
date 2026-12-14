package com.glasstv.launcher;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java ISO/IEC 18004 QR Code encoder (Byte mode, ECC level M, Versions 1 to 6).
 * Keeps the APK zero-dependency while generating live QR codes for the TV's current LAN IP.
 */
public final class QrCodeEncoder {

    private static final int[] DATA_CAPACITY_BYTES_M = {0, 14, 26, 42, 62, 84, 106};
    private static final int[] TOTAL_CODEWORDS = {0, 26, 44, 70, 100, 134, 172};
    private static final int[] EC_CODEWORDS_PER_BLOCK_M = {0, 10, 16, 26, 18, 24, 16};
    private static final int[] NUM_BLOCKS_M = {0, 1, 1, 1, 2, 2, 4};
    private static final int[][] ALIGNMENT_POSITIONS = {
            {},
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34}
    };

    private QrCodeEncoder() {
    }

    public static boolean[][] encode(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        int version = selectVersion(payload.length);
        int size = version * 4 + 17;

        byte[] dataCodewords = buildDataCodewords(payload, version);
        byte[] finalStream = interleaveWithEcc(dataCodewords, version);

        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version);
        drawCodewords(modules, isFunction, finalStream);

        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] candidate = copyMatrix(modules);
            applyMask(candidate, isFunction, mask);
            drawFormatBits(candidate, isFunction, mask);
            int penalty = computePenalty(candidate);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                bestMask = mask;
            }
        }

        applyMask(modules, isFunction, bestMask);
        drawFormatBits(modules, isFunction, bestMask);
        return modules;
    }

    private static int selectVersion(int byteLength) {
        for (int version = 1; version <= 6; version++) {
            if (byteLength <= DATA_CAPACITY_BYTES_M[version]) {
                return version;
            }
        }
        throw new IllegalArgumentException("Payload too long for QR versions 1-6: " + byteLength + " bytes");
    }

    private static byte[] buildDataCodewords(byte[] payload, int version) {
        int totalDataCodewords = TOTAL_CODEWORDS[version] - EC_CODEWORDS_PER_BLOCK_M[version] * NUM_BLOCKS_M[version];
        int totalDataBits = totalDataCodewords * 8;
        BitBuffer bits = new BitBuffer();

        // Mode indicator 0100 (Byte mode) + 8-bit character count (Versions 1-9).
        bits.appendBits(0b0100, 4);
        bits.appendBits(payload.length, 8);
        for (byte b : payload) {
            bits.appendBits(b & 0xFF, 8);
        }

        int terminatorBits = Math.min(4, totalDataBits - bits.length);
        bits.appendBits(0, terminatorBits);
        bits.appendBits(0, (8 - (bits.length % 8)) % 8);

        int padByte = 0xEC;
        while (bits.length < totalDataBits) {
            bits.appendBits(padByte, 8);
            padByte = (padByte == 0xEC) ? 0x11 : 0xEC;
        }
        return bits.toByteArray();
    }

    private static byte[] interleaveWithEcc(byte[] data, int version) {
        int numBlocks = NUM_BLOCKS_M[version];
        int ecLen = EC_CODEWORDS_PER_BLOCK_M[version];
        int dataPerBlock = data.length / numBlocks;

        byte[][] dataBlocks = new byte[numBlocks][dataPerBlock];
        byte[][] ecBlocks = new byte[numBlocks][ecLen];
        byte[] divisor = reedSolomonComputeDivisor(ecLen);

        for (int block = 0; block < numBlocks; block++) {
            System.arraycopy(data, block * dataPerBlock, dataBlocks[block], 0, dataPerBlock);
            ecBlocks[block] = reedSolomonComputeRemainder(dataBlocks[block], divisor);
        }

        byte[] result = new byte[TOTAL_CODEWORDS[version]];
        int offset = 0;
        for (int i = 0; i < dataPerBlock; i++) {
            for (int block = 0; block < numBlocks; block++) {
                result[offset++] = dataBlocks[block][i];
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int block = 0; block < numBlocks; block++) {
                result[offset++] = ecBlocks[block][i];
            }
        }
        return result;
    }

    private static byte[] reedSolomonComputeDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte) reedSolomonMultiply(result[j] & 0xFF, root);
                if (j + 1 < degree) {
                    result[j] ^= result[j + 1];
                }
            }
            root = reedSolomonMultiply(root, 0x02);
        }
        return result;
    }

    private static byte[] reedSolomonComputeRemainder(byte[] data, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) {
                result[i] ^= (byte) reedSolomonMultiply(divisor[i] & 0xFF, factor);
            }
        }
        return result;
    }

    private static int reedSolomonMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(boolean[][] modules, boolean[][] isFunction, int version) {
        int size = modules.length;

        for (int i = 0; i < size; i++) {
            setFunctionModule(modules, isFunction, 6, i, i % 2 == 0);
            setFunctionModule(modules, isFunction, i, 6, i % 2 == 0);
        }

        drawFinderPattern(modules, isFunction, 3, 3);
        drawFinderPattern(modules, isFunction, size - 4, 3);
        drawFinderPattern(modules, isFunction, 3, size - 4);

        int[] align = ALIGNMENT_POSITIONS[version];
        for (int row : align) {
            for (int col : align) {
                boolean nearTopLeft = (row == 6 && col == 6);
                boolean nearTopRight = (row == 6 && col == size - 7);
                boolean nearBottomLeft = (row == size - 7 && col == 6);
                if (!nearTopLeft && !nearTopRight && !nearBottomLeft) {
                    drawAlignmentPattern(modules, isFunction, col, row);
                }
            }
        }

        // Reserve format information areas (actual bits written after mask selection).
        drawFormatBits(modules, isFunction, 0);
    }

    private static void drawFinderPattern(boolean[][] modules, boolean[][] isFunction, int cx, int cy) {
        int size = modules.length;
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx;
                int y = cy + dy;
                if (x >= 0 && x < size && y >= 0 && y < size) {
                    int dist = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunctionModule(modules, isFunction, x, y, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void drawAlignmentPattern(boolean[][] modules, boolean[][] isFunction, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunctionModule(modules, isFunction, cx + dx, cy + dy, dist != 1);
            }
        }
    }

    private static void drawFormatBits(boolean[][] modules, boolean[][] isFunction, int mask) {
        int size = modules.length;
        // ECC level M format indicator is 00 (0).
        int data = (0b00 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) {
            setFunctionModule(modules, isFunction, 8, i, ((bits >>> i) & 1) != 0);
        }
        setFunctionModule(modules, isFunction, 8, 7, ((bits >>> 6) & 1) != 0);
        setFunctionModule(modules, isFunction, 8, 8, ((bits >>> 7) & 1) != 0);
        setFunctionModule(modules, isFunction, 7, 8, ((bits >>> 8) & 1) != 0);
        for (int i = 9; i < 15; i++) {
            setFunctionModule(modules, isFunction, 14 - i, 8, ((bits >>> i) & 1) != 0);
        }

        for (int i = 0; i < 8; i++) {
            setFunctionModule(modules, isFunction, size - 1 - i, 8, ((bits >>> i) & 1) != 0);
        }
        for (int i = 8; i < 15; i++) {
            setFunctionModule(modules, isFunction, 8, size - 15 + i, ((bits >>> i) & 1) != 0);
        }
        setFunctionModule(modules, isFunction, 8, size - 8, true);
    }

    private static void drawCodewords(boolean[][] modules, boolean[][] isFunction, byte[] data) {
        int size = modules.length;
        int bitIndex = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < size; vert++) {
                boolean upward = ((right + 1) & 2) == 0;
                int y = upward ? (size - 1 - vert) : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!isFunction[y][x]) {
                        boolean dark = false;
                        if (bitIndex < totalBits) {
                            dark = (((data[bitIndex >>> 3] & 0xFF) >>> (7 - (bitIndex & 7))) & 1) != 0;
                            bitIndex++;
                        }
                        modules[y][x] = dark;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] modules, boolean[][] isFunction, int mask) {
        int size = modules.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (isFunction[y][x]) {
                    continue;
                }
                boolean invert;
                switch (mask) {
                    case 0:
                        invert = (x + y) % 2 == 0;
                        break;
                    case 1:
                        invert = y % 2 == 0;
                        break;
                    case 2:
                        invert = x % 3 == 0;
                        break;
                    case 3:
                        invert = (x + y) % 3 == 0;
                        break;
                    case 4:
                        invert = (x / 3 + y / 2) % 2 == 0;
                        break;
                    case 5:
                        invert = (x * y) % 2 + (x * y) % 3 == 0;
                        break;
                    case 6:
                        invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0;
                        break;
                    case 7:
                        invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0;
                        break;
                    default:
                        invert = false;
                }
                modules[y][x] ^= invert;
            }
        }
    }

    private static int computePenalty(boolean[][] modules) {
        int size = modules.length;
        int penalty = 0;

        for (int y = 0; y < size; y++) {
            int runLen = 1;
            for (int x = 1; x < size; x++) {
                if (modules[y][x] == modules[y][x - 1]) {
                    runLen++;
                    if (runLen == 5) {
                        penalty += 3;
                    } else if (runLen > 5) {
                        penalty++;
                    }
                } else {
                    runLen = 1;
                }
            }
        }

        for (int x = 0; x < size; x++) {
            int runLen = 1;
            for (int y = 1; y < size; y++) {
                if (modules[y][x] == modules[y - 1][x]) {
                    runLen++;
                    if (runLen == 5) {
                        penalty += 3;
                    } else if (runLen > 5) {
                        penalty++;
                    }
                } else {
                    runLen = 1;
                }
            }
        }

        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean color = modules[y][x];
                if (color == modules[y][x + 1] && color == modules[y + 1][x] && color == modules[y + 1][x + 1]) {
                    penalty += 3;
                }
            }
        }

        int darkCount = 0;
        for (boolean[] row : modules) {
            for (boolean cell : row) {
                if (cell) {
                    darkCount++;
                }
            }
        }
        int total = size * size;
        int k = Math.abs(darkCount * 20 - total * 10) / total;
        penalty += k * 10;
        return penalty;
    }

    private static void setFunctionModule(boolean[][] modules, boolean[][] isFunction, int x, int y, boolean dark) {
        modules[y][x] = dark;
        isFunction[y][x] = true;
    }

    private static boolean[][] copyMatrix(boolean[][] source) {
        boolean[][] copy = new boolean[source.length][];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i].clone();
        }
        return copy;
    }

    private static final class BitBuffer {
        private byte[] buffer = new byte[256];
        int length;

        void appendBits(int value, int bitCount) {
            for (int i = bitCount - 1; i >= 0; i--) {
                int byteIndex = length >>> 3;
                if (byteIndex >= buffer.length) {
                    byte[] resized = new byte[buffer.length * 2];
                    System.arraycopy(buffer, 0, resized, 0, buffer.length);
                    buffer = resized;
                }
                if (((value >>> i) & 1) != 0) {
                    buffer[byteIndex] |= (byte) (1 << (7 - (length & 7)));
                }
                length++;
            }
        }

        byte[] toByteArray() {
            byte[] out = new byte[(length + 7) >>> 3];
            System.arraycopy(buffer, 0, out, 0, out.length);
            return out;
        }
    }
}
