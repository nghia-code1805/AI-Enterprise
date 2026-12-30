/** Tiếng "bíp" ngắn, trầm khi quét không được: người quét nhìn hàng chứ không nhìn màn hình. Trình duyệt không cho phát thì thôi. */
export function beep(): void {
  try {
    const audio = new AudioContext();
    const tone = audio.createOscillator();
    tone.type = 'square';
    tone.frequency.value = 220;
    tone.connect(audio.destination);
    tone.onended = () => void audio.close();
    tone.start();
    tone.stop(audio.currentTime + 0.25);
  } catch {
    // Không có tiếng thì còn dòng chữ.
  }
}
