// 한 쪽 안의 회의: 가짜 카메라(또는 그림)를 RTCPeerConnection 하나가 보내고 다른 하나가 받는다. 망에는 나가지 않는다.
// 누가 만들고 푸는지, 한 장에 얼마나 걸리는지는 크롬이 세는 것(getStats)을 그대로 쓴다.
const rtc = (() => {
  let a, b, track, held, last, source = 'camera';
  const BARS = [[200, 40, 40], [40, 160, 40], [40, 40, 200], [128, 128, 128]];
  const only = (r, kinds) => Object.values(Object.fromEntries(r)).filter(x => x.type === kinds && x.kind === 'video')[0] || {};
  // 움직이는 그림. 글과 얇은 선이 있어 화면 공유에 가깝다
  function drawn(w, h, fps) {
    const c = document.createElement('canvas'); c.width = w; c.height = h; const g = c.getContext('2d'); let n = 0;
    setInterval(() => { n++; g.fillStyle = '#223'; g.fillRect(0, 0, w, h); g.fillStyle = '#eee'; g.font = `${h / 24 | 0}px monospace`;
      for (let y = 1; y < 24; y++) g.fillText(`line ${y + (n >> 3)} the quick brown fox jumps over ${n}`, 8, y * h / 24);
      g.fillStyle = `hsl(${n} 80% 50%)`; g.beginPath(); g.arc(w / 2 + w / 3 * Math.sin(n / 20), h / 2, h / 8, 0, 7); g.fill();
      BARS.forEach((p, i) => { g.fillStyle = `rgb(${p})`; g.fillRect(i * w / 8, h * 5 / 6, w / 8, h / 6) }) }, 1000 / fps);
    return c.captureStream(fps).getVideoTracks()[0];
  }
  async function start(codec, w, h, fps, kbps, from) {
    await stop(); const many = (from || '').endsWith('-many'); source = (from || 'camera').replace('-many', '');
    held = source === 'drawn' ? (await navigator.mediaDevices.getUserMedia({ video: true })).getVideoTracks()[0] : null;   // 카메라를 쥔 쪽에만 인코더의 이름을 알린다
    track = source === 'drawn' ? drawn(w, h, fps) : (await navigator.mediaDevices.getUserMedia({ video: { width: w, height: h, frameRate: fps } })).getVideoTracks()[0];
    a = new RTCPeerConnection; b = new RTCPeerConnection;
    a.onicecandidate = e => b.addIceCandidate(e.candidate); b.onicecandidate = e => a.addIceCandidate(e.candidate);
    b.ontrack = e => { v.srcObject = e.streams[0] || new MediaStream([e.track]); v.play() };
    const t = a.addTransceiver(track, { direction: 'sendonly', sendEncodings: many ? [4, 2, 1].map((n, i) => ({ rid: 'r' + i, scaleResolutionDownBy: n, maxBitrate: kbps * 1000 / (n * n) })) : [{ maxBitrate: kbps * 1000, maxFramerate: fps }] });
    const all = RTCRtpSender.getCapabilities('video').codecs, want = all.filter(x => x.mimeType.toLowerCase() === 'video/' + codec);
    t.setCodecPreferences(want);
    await a.setLocalDescription(); await b.setRemoteDescription(a.localDescription);
    // 처음부터 바라는 비트레이트로: 크롬은 300kbps 에서 천천히 올린다
    await b.setLocalDescription(); const sdp = b.localDescription.sdp.replace(/(a=mid:.*\r\n)/, `$1b=AS:${kbps * 2}\r\n`).replace(/(a=fmtp:\d+ [^\r]*)/g, `$1;x-google-start-bitrate=${kbps}`);
    // 여러 크기를 함께(simulcast): 받는 쪽인 크롬은 받겠다고 답하지 않는다. 회의 서버가 하는 답을 적어 준다. 받은 그림은 보지 않고 누가 만드는지만 본다
    await a.setRemoteDescription({ type: 'answer', sdp: many ? sdp.trimEnd() + '\r\na=rid:r0 recv\r\na=rid:r1 recv\r\na=rid:r2 recv\r\na=simulcast:recv r0;r1;r2\r\n' : sdp }); last = null;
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
  // 받은 그림의 색. drawn 의 왼쪽 아래 네 칸은 빨강·초록·파랑·회색이다: 바란 것과 가장 먼 차이
  function colors() {
    const c = document.createElement('canvas'), g = c.getContext('2d', { willReadFrequently: true }); c.width = 320; c.height = 180; g.drawImage(v, 0, 0, 320, 180);
    const got = BARS.map((_, i) => [...g.getImageData(20 + i * 40, 165, 1, 1).data].slice(0, 3));
    return source === 'drawn' ? `${JSON.stringify(got)} 가장 먼 차이 ${Math.max(...got.flatMap((p, i) => p.map((x, k) => Math.abs(x - BARS[i][k]))))}` : 'drawn 이 아님';
  }
  // 크기마다 누가 만드는지 (simulcast)
  const layers = async () => JSON.stringify(Object.values(Object.fromEntries(await a.getStats())).filter(x => x.type === 'outbound-rtp').map(x => `${x.rid || ''} ${x.frameWidth}x${x.frameHeight} ${x.encoderImplementation} ${x.scalabilityMode || ''} ${x.framesEncoded}장`));
  const change = f => { const s = a.getSenders()[0], p = s.getParameters(); f(p.encodings[0]); return s.setParameters(p).then(() => 'ok', String) };
  async function stop() { for (const c of [a, b]) c && c.close(); track && track.stop(); held && held.stop(); a = b = track = null; v.srcObject = null; return 'ok' }
  return { start, state, stop, colors, layers, rate: k => change(e => e.maxBitrate = k * 1000), scale: n => change(e => e.scaleResolutionDownBy = n),
    key: () => { const s = a.getSenders()[0]; return s.setParameters(s.getParameters(), { encodingOptions: [{ keyFrame: true }] }).then(() => 'ok', String) } };
})();
