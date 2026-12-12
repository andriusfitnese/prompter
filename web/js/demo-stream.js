// Stand-in "camera" for trying the app without one: open the app with ?demo.
// A moving test pattern with a frame counter, and a tone that comes and goes
// like speech (1.5 s quiet, then bursts, then quiet) so the trim handles have
// something to find.
export function demoStream() {
  const canvas = document.createElement('canvas');
  canvas.width = 1080; canvas.height = 1920;
  const g = canvas.getContext('2d');
  let frame = 0;
  const t0 = performance.now();
  const draw = () => {
    const t = (performance.now() - t0) / 1000;
    const hue = (t * 40) % 360;
    g.fillStyle = `hsl(${hue} 40% 22%)`;
    g.fillRect(0, 0, canvas.width, canvas.height);
    g.fillStyle = '#fff';
    g.font = 'bold 120px system-ui';
    g.textAlign = 'center';
    g.fillText(`frame ${frame}`, 540, 980);
    g.font = '60px system-ui';
    g.fillText(`${t.toFixed(2)} s`, 540, 1100);
    g.fillStyle = '#ffd400';
    g.fillRect((t * 300) % 1080, 1300, 60, 60);
    frame++;
  };
  const timer = setInterval(draw, 1000 / 30);
  draw();
  const video = canvas.captureStream(30);

  const ctx = new (window.AudioContext || window.webkitAudioContext)();
  const osc = ctx.createOscillator();
  osc.frequency.value = 180;
  const gain = ctx.createGain();
  gain.gain.value = 0;
  const dest = ctx.createMediaStreamDestination();
  osc.connect(gain).connect(dest);
  osc.start();
  // "speech" every 8 seconds: quiet 1.5 s, talk 5 s, quiet 1.5 s
  const shape = setInterval(() => {
    const s = ((performance.now() - t0) / 1000) % 8;
    const talking = s > 1.5 && s < 6.5;
    const syllable = 0.5 + 0.5 * Math.sin(s * 20);
    gain.gain.setTargetAtTime(talking ? 0.25 * syllable + 0.05 : 0.0005, ctx.currentTime, 0.01);
  }, 30);

  const stream = new MediaStream([...video.getVideoTracks(), ...dest.stream.getAudioTracks()]);
  const stop = stream.getTracks()[0].stop.bind(stream.getTracks()[0]);
  stream.getTracks()[0].stop = () => { clearInterval(timer); clearInterval(shape); try { osc.stop(); ctx.close(); } catch { /* closed */ } stop(); };
  return stream;
}
