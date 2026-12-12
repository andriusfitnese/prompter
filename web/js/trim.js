// Frame-exact trimming in the browser, without losing quality.
//
// "Smart cut": the video is copied as it is, except the frames between the start
// handle and the next keyframe, which are decoded and re-encoded (WebCodecs) so the
// clip can start on any frame. Audio is copied. Only when the re-encoded part can't
// be joined to the original (different encoder settings) or the video has B-frames
// does it re-encode the whole clip, still at high bitrate.
// Without WebCodecs it cuts at the keyframe just before the start handle, which
// never cuts into speech, and says so.
import {
  Input, Output, BlobSource, BufferTarget, Mp4OutputFormat, WebMOutputFormat, ALL_FORMATS,
  EncodedPacketSink, EncodedVideoPacketSource, EncodedAudioPacketSource, EncodedPacket,
} from '../vendor/mediabunny.min.mjs';

const EPS = 1 / 120; // well under half a frame at 30 fps

// Yield to the event loop without setTimeout (which background tabs slow to 1 s).
const yieldNow = () => new Promise((r) => { const ch = new MessageChannel(); ch.port1.onmessage = () => r(); ch.port2.postMessage(0); });

export function canReencode() {
  return typeof VideoDecoder === 'function' && typeof VideoEncoder === 'function';
}

function bytesEqual(a, b) {
  if (!a || !b) return !a && !b;
  const x = a instanceof Uint8Array ? a : new Uint8Array(ArrayBuffer.isView(a) ? a.buffer : a, a.byteOffset || 0, a.byteLength);
  const y = b instanceof Uint8Array ? b : new Uint8Array(ArrayBuffer.isView(b) ? b.buffer : b, b.byteOffset || 0, b.byteLength);
  if (x.byteLength !== y.byteLength) return false;
  for (let i = 0; i < x.byteLength; i++) if (x[i] !== y[i]) return false;
  return true;
}

/**
 * Trims `blob` to [start, end] seconds (times as the player shows them).
 * Returns { blob, method: 'copy' | 'smart' | 'reencode' | 'keyframe', note }.
 */
export async function trimVideo(blob, start, end, onProgress = () => {}) {
  const input = new Input({ source: new BlobSource(blob), formats: ALL_FORMATS });
  try {
    const vt = await input.getPrimaryVideoTrack();
    const at = await input.getPrimaryAudioTrack();
    if (!vt) throw new Error('No video track');
    const origin = await input.getFirstTimestamp();
    const s = origin + start;
    const e = origin + end;
    const isMp4 = (await input.getMimeType()).includes('mp4');
    const vCodec = vt.codec;
    const vConfig = await vt.getDecoderConfig();
    const rotation = await vt.getRotation();
    const vSink = new EncodedPacketSink(vt);
    const opts = { verifyKeyPackets: true };

    // Look at the packets once: find keyframes and B-frames, estimate bitrate.
    const packets = [];
    let hasB = false, maxTs = -Infinity, bytes = 0;
    for await (const p of vSink.packets(undefined, undefined, { metadataOnly: false })) {
      packets.push(p);
      if (p.timestamp < maxTs - EPS) hasB = true;
      maxTs = Math.max(maxTs, p.timestamp);
      bytes += p.byteLength;
    }
    const lastTs = packets.length ? maxTs : 0;
    const bitrate = Math.max(8e6, Math.min(25e6, Math.round((bytes * 8) / Math.max(1, lastTs - packets[0].timestamp))));
    const keyBefore = await vSink.getKeyPacket(s + EPS, opts) || await vSink.getFirstKeyPacket(opts);
    const nextKey = keyBefore ? await vSink.getNextKeyPacket(keyBefore, opts) : null;

    const output = new Output({
      format: isMp4 ? new Mp4OutputFormat({ fastStart: 'in-memory' }) : new WebMOutputFormat(),
      target: new BufferTarget(),
    });
    const vOut = new EncodedVideoPacketSource(vCodec);
    output.addVideoTrack(vOut, { rotation });
    let aOut = null;
    if (at) { aOut = new EncodedAudioPacketSource(at.codec); output.addAudioTrack(aOut); }
    await output.start();

    let method;
    let note = '';
    const startsOnKey = keyBefore && Math.abs(keyBefore.timestamp - s) < EPS;
    if (startsOnKey && !hasB) {
      method = 'copy';
      await copyVideo(packets, keyBefore.sequenceNumber, s, e, vOut, vConfig);
    } else if (!canReencode() || !vConfig) {
      method = 'keyframe';
      const shift = s - keyBefore.timestamp;
      await copyVideo(packets, keyBefore.sequenceNumber, keyBefore.timestamp, e, vOut, vConfig);
      note = `Started ${shift.toFixed(2)} s early: this browser can't cut between keyframes.`;
      await copyAudio(at, keyBefore.timestamp, e, aOut);
      await output.finalize();
      return { blob: new Blob([output.target.buffer], { type: isMp4 ? 'video/mp4' : 'video/webm' }), method, note };
    } else {
      const smart = !hasB && nextKey && nextKey.timestamp < e;
      method = await reencode({ packets, keyBefore, nextKey: smart ? nextKey : null, s, e, vConfig, vOut, bitrate, onProgress });
    }
    await copyAudio(at, s, e, aOut);
    onProgress(1);
    await output.finalize();
    return { blob: new Blob([output.target.buffer], { type: isMp4 ? 'video/mp4' : 'video/webm' }), method, note };
  } finally {
    try { input.dispose?.(); } catch { /* nothing to free */ }
  }
}

async function copyVideo(packets, fromSeq, s, e, vOut, vConfig) {
  let first = true;
  for (const p of packets) {
    if (p.sequenceNumber < fromSeq) continue;
    if (p.timestamp >= e - EPS) continue; // presentation after the end handle
    const ts = Math.max(0, p.timestamp - s);
    await vOut.add(p.clone({ timestamp: ts }), first ? { decoderConfig: vConfig } : undefined);
    first = false;
  }
}

async function copyAudio(at, s, e, aOut) {
  if (!at || !aOut) return;
  const sink = new EncodedPacketSink(at);
  const config = await at.getDecoderConfig();
  let first = true;
  for await (const p of sink.packets()) {
    if (p.timestamp < s - 1e-6) continue; // never write audio before the first frame
    if (p.timestamp >= e) break;
    await aOut.add(p.clone({ timestamp: p.timestamp - s }), first ? { decoderConfig: config } : undefined);
    first = false;
  }
}

/**
 * Decodes from the keyframe before `s` and re-encodes frames from `s` on.
 * With `nextKey`, stops re-encoding there and copies the rest if the encoder's
 * parameter sets match the original; otherwise re-encodes up to `e`.
 */
async function reencode({ packets, keyBefore, nextKey, s, e, vConfig, vOut, bitrate, onProgress }) {
  const decCfg = { ...vConfig };
  delete decCfg.rotation; delete decCfg.flip; // keep frames in coded orientation; the container carries rotation
  const encoded = [];
  let encMeta = null;
  let encError = null;
  const encoder = new VideoEncoder({
    output: (chunk, meta) => { encoded.push(chunk); if (meta?.decoderConfig && !encMeta) encMeta = meta; },
    error: (err) => { encError = err; },
  });
  let configured = false;
  let frameIndex = 0;
  let spliceAt = nextKey ? nextKey.timestamp : Infinity;
  const pendingFrames = [];
  const decoder = new VideoDecoder({
    output: (frame) => pendingFrames.push(frame),
    error: (err) => { encError = err; },
  });
  decoder.configure(decCfg);

  const encodeReady = async () => {
    while (pendingFrames.length) {
      const frame = pendingFrames.shift();
      const t = frame.timestamp / 1e6;
      if (t < s - EPS || t >= Math.min(e, spliceAt) - EPS) { frame.close(); continue; }
      if (!configured) {
        encoder.configure({
          // the visible size, not the decoder's padded one, or the parameter sets differ
          codec: vConfig.codec, width: frame.visibleRect?.width ?? frame.displayWidth, height: frame.visibleRect?.height ?? frame.displayHeight,
          bitrate, framerate: 30, latencyMode: 'quality',
          ...(vConfig.codec.startsWith('avc') ? { avc: { format: 'avc' } } : {}),
        });
        configured = true;
      }
      const shifted = new VideoFrame(frame, { timestamp: Math.max(0, Math.round((t - s) * 1e6)), duration: frame.duration ?? undefined });
      frame.close();
      encoder.encode(shifted, { keyFrame: frameIndex % 60 === 0 });
      shifted.close();
      frameIndex++;
      while (encoder.encodeQueueSize > 8) await yieldNow();
    }
  };

  const total = packets.filter((p) => p.timestamp >= s && p.timestamp < e).length || 1;
  let fed = 0;
  const feed = async (fromSeq, untilTs) => {
    for (const p of packets) {
      if (p.sequenceNumber < fromSeq) continue;
      if (p.timestamp >= untilTs - EPS && p.type === 'key' && p.sequenceNumber !== fromSeq) break;
      if (p.timestamp >= e + 1) break;
      decoder.decode(p.toEncodedVideoChunk());
      fed++;
      while (decoder.decodeQueueSize > 4) await yieldNow();
      await encodeReady();
      if (encError) throw encError;
      onProgress(Math.min(0.95, fed / total));
    }
    await decoder.flush();
    await encodeReady();
  };

  // 1) the head: from the keyframe before s up to the next keyframe (or the end)
  await feed(keyBefore.sequenceNumber, spliceAt);
  await encoder.flush();
  if (encError) throw encError;

  let method = 'reencode';
  if (nextKey) {
    const match = encMeta && bytesEqual(encMeta.decoderConfig?.description, vConfig.description)
      && encMeta.decoderConfig?.codec === vConfig.codec;
    if (match) {
      method = 'smart';
    } else {
      // can't join re-encoded frames to the original stream: re-encode the rest too
      spliceAt = Infinity;
      await feed(nextKey.sequenceNumber, Infinity);
      await encoder.flush();
      if (encError) throw encError;
    }
  }
  decoder.close();
  encoder.close();

  // write the re-encoded frames, then (smart cut) the copied remainder
  const first = encoded[0];
  if (!first) throw new Error('Nothing to encode in the chosen range');
  const outConfig = encMeta?.decoderConfig ?? vConfig;
  for (let i = 0; i < encoded.length; i++) {
    const pkt = EncodedPacket.fromEncodedChunk(encoded[i]);
    await vOut.add(pkt.timestamp < 0 ? pkt.clone({ timestamp: 0 }) : pkt, i === 0 ? { decoderConfig: outConfig } : undefined);
  }
  if (method === 'smart') {
    for (const p of packets) {
      if (p.sequenceNumber < nextKey.sequenceNumber) continue;
      if (p.timestamp >= e - EPS) continue;
      await vOut.add(p.clone({ timestamp: p.timestamp - s }));
    }
  }
  return method;
}
