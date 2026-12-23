package org.webrtc;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import java.util.Map;

/**
 * Mika: H.264 encoder factory that accepts whatever AVC encoder the phone has (hardware first, any software one otherwise).
 * libwebrtc's own HardwareVideoEncoderFactory only allows a short list of codec name prefixes, so on many current phones
 * it offers no H.264 at all. It lives in org.webrtc because HardwareVideoEncoder's constructor is package-private.
 * Byte-buffer mode only (no shared EGL context): frames come in as I420.
 */
public final class AnyH264EncoderFactory implements VideoEncoderFactory {
    private static final String AVC = "video/avc";
    private final MediaCodecInfo codec = pick();

    private static MediaCodecInfo pick() {
        MediaCodecInfo fallback = null;
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!info.isEncoder()) continue;
            boolean avc = false;
            for (String t : info.getSupportedTypes()) if (t.equalsIgnoreCase(AVC)) avc = true;
            if (!avc) continue;
            if (MediaCodecUtils.selectColorFormat(MediaCodecUtils.ENCODER_COLOR_FORMATS, info.getCapabilitiesForType(AVC)) == null) continue;
            if (info.isHardwareAccelerated()) return info;
            if (fallback == null) fallback = info;
        }
        return fallback;
    }

    /** The encoder that will be used, for diagnostics; null when the phone has none. */
    public String codecName() {
        return codec == null ? null : codec.getName();
    }

    @Override
    public VideoEncoder createEncoder(VideoCodecInfo input) {
        if (codec == null || !"H264".equalsIgnoreCase(input.getName())) return null;
        Integer yuv = MediaCodecUtils.selectColorFormat(MediaCodecUtils.ENCODER_COLOR_FORMATS, codec.getCapabilitiesForType(AVC));
        return new HardwareVideoEncoder(new MediaCodecWrapperFactoryImpl(), codec.getName(), VideoCodecMimeType.H264,
            null, yuv, input.params, 3600, 0, new BaseBitrateAdjuster(), null);
    }

    @Override
    public VideoCodecInfo[] getSupportedCodecs() {
        if (codec == null) return new VideoCodecInfo[0];
        Map<String, String> baseline = MediaCodecUtils.getCodecProperties(VideoCodecMimeType.H264, false);
        return new VideoCodecInfo[] { new VideoCodecInfo("H264", baseline, new java.util.ArrayList<>()) };
    }
}
