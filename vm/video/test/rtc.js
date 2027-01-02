// 한 쪽 안의 회의: 가짜 카메라(또는 그림)를 RTCPeerConnection 하나가 보내고 다른 하나가 받는다. 망에는 나가지 않는다.
// 누가 만들고 푸는지, 한 장에 얼마나 걸리는지는 크롬이 세는 것(getStats)을 그대로 쓴다.
const rtc = (() => {
  let a, b, track, last, source = 'camera';
  const only = (r, kinds) => Object.values(Object.fromEntries(r)).filter(x => x.type === kinds && x.kind === 'video')[0] || {};
  // 움직이는 그림. 글과 얇은 선이 있어 화면 공유에 가깝다
  function drawn(w, h, fps) {
    const c = document.createElement('canvas'); c.width = w; c.height = h; const g = c.getContext('2d'); let n = 0;
    setInterval(() => { n++; g.fillStyle = '#223'; g.fillRect(0, 0, w, h); g.fillStyle = '#eee'; g.font = `${h / 24 | 0}px monospace`;
      for (let y = 1; y < 24; y++) g.fillText(`line ${y + (n >> 3)} the quick brown fox jumps over ${n}`, 8, y * h / 24);
      g.fillStyle = `hsl(${n} 80% 50%)`; g.beginPath(); g.arc(w / 2 + w / 3 * Math.sin(n / 20), h / 2, h / 8, 0, 7); g.fill() }, 1000 / fps);
    return c.captureStream(fps).getVideoTracks()[0];
  }
  async function start(codec, w, h, fps, kbps, from) {
    await stop(); source = from || 'camera';
    track = source === 'drawn' ? drawn(w, h, fps) : (await navigator.mediaDevices.getUserMedia({ video: { width: w, height: h, frameRate: fps } })).getVideoTracks()[0];
    a = new RTCPeerConnection; b = new RTCPeerConnection;
    a.onicecandidate = e => b.addIceCandidate(e.candidate); b.onicecandidate = e => a.addIceCandidate(e.candidate);
    b.ontrack = e => { v.srcObject = e.streams[0] || new MediaStream([e.track]); v.play() };
    const t = a.addTransceiver(track, { direction: 'sendonly', sendEncodings: [{ maxBitrate: kbps * 1000, maxFramerate: fps }] });
    const all = RTCRtpSender.getCapabilities('video').codecs, want = all.filter(x => x.mimeType.toLowerCase() === 'video/' + codec);
    t.setCodecPreferences(want);
    await a.setLocalDescription(); await b.setRemoteDescription(a.localDescription);
    // 처음부터 바라는 비트레이트로: 크롬은 300kbps 에서 천천히 올린다
    await b.setLocalDescription(); const sdp = b.localDescription.sdp.replace(/(a=mid:.*\r\n)/, `$1b=AS:${kbps * 2}\r\n`).replace(/(a=fmtp:\d+ [^\r]*)/g, `$1;x-google-start-bitrate=${kbps}`);
    await a.setRemoteDescription({ type: 'answer', sdp }); last = null;
    return `${track.label} ${JSON.stringify(track.getSettings().width)}x${track.getSettings().height} ${want.map(x => (x.sdpFmtpLine || '').match(/profile-level-id=(\w+)/)?.[1] || '').join(' ')}`;
  }
  // 앞에 부른 뒤로의 것
  async function state() {
    const o = only(await a.getStats(), 'outbound-rtp'), i = only(await b.getStats(), 'inbound-rtp'), p = last; last = { o, i };
    const d = (x, y) => (x || 0) - (y || 0), q = p || { o: {}, i: {} }, n = d(o.framesEncoded, q.o.framesEncoded), m = d(i.framesDecoded, q.i.framesDecoded), ms = o.timestamp - (q.o.timestamp || 0);
    return JSON.stringify({ link: a.connectionState, enc: o.encoderImplementation, hw: o.powerEfficientEncoder, size: `${o.frameWidth}x${o.frameHeight}`, fps: o.framesPerSecond, frames: n, keys: o.keyFramesEncoded, encMs: n ? +(d(o.totalEncodeTime, q.o.totalEncodeTime) / n * 1000).toFixed(1) : null,
      kbps: p ? Math.round(d(o.bytesSent, q.o.bytesSent) * 8 / ms) : null, target: Math.round(o.targetBitrate / 1000), qp: n && o.qpSum !== undefined ? +(d(o.qpSum, q.o.qpSum) / n).toFixed(1) : null, limit: o.qualityLimitationReason,
      dec: i.decoderImplementation, decMs: m ? +(d(i.totalDecodeTime, q.i.totalDecodeTime) / m * 1000).toFixed(1) : null, got: m, drop: i.framesDropped, freeze: i.freezeCount, pli: i.pliCount, lost: i.packetsLost,
      delayMs: m ? Math.round(d(i.jitterBufferDelay, q.i.jitterBufferDelay) / m * 1000) : null });
  }
  const change = f => { const s = a.getSenders()[0], p = s.getParameters(); f(p.encodings[0]); return s.setParameters(p).then(() => 'ok', String) };
  async function stop() { for (const c of [a, b]) c && c.close(); track && track.stop(); a = b = track = null; v.srcObject = null; return 'ok' }
  return { start, state, stop, rate: k => change(e => e.maxBitrate = k * 1000), scale: n => change(e => e.scaleResolutionDownBy = n),
    key: () => { const s = a.getSenders()[0]; return s.setParameters(s.getParameters(), { encodingOptions: [{ keyFrame: true }] }).then(() => 'ok', String) } };
})();
