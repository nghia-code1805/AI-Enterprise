#!/usr/bin/env node
/**
 * Hook SessionStart: đưa vào ngữ cảnh một tóm tắt ngắn — nhánh git, JDK đang trỏ tới,
 * giai đoạn đang làm (docs/phases) và vài việc kế tiếp chưa xong.
 * Chỉ đọc file, không gọi git/java, để chạy nhanh trên mọi máy.
 */
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const lines = ['Bối cảnh MEP (hook SessionStart):'];

// Nhánh git (worktree có .git là file → bỏ qua).
try {
  const head = readFileSync(join(ROOT, '.git', 'HEAD'), 'utf8').trim();
  lines.push(`- Nhánh git: ${head.startsWith('ref: refs/heads/') ? head.slice(16) : `${head.slice(0, 12)} (detached)`}`);
} catch {
  /* không phải repo git thường */
}

// JDK: build cần JDK 21 (máy dev có thể mặc định JDK 8).
const javaHome = process.env.JAVA_HOME;
let jdk;
if (!javaHome) {
  jdk = 'JAVA_HOME chưa đặt — đặt JAVA_HOME tới JDK 21 trước khi build (CLAUDE.md, mục Lệnh).';
} else {
  try {
    const major = Number(/JAVA_VERSION="(?:1\.)?(\d+)/.exec(readFileSync(join(javaHome, 'release'), 'utf8'))?.[1]);
    jdk = major >= 21
      ? `JDK ${major} (JAVA_HOME) — dùng được ./mvnw ngay; chạy JAR thì gọi "$JAVA_HOME/bin/java".`
      : `JAVA_HOME trỏ JDK ${major || '?'} — CẦN JDK 21: đặt lại JAVA_HOME trước khi build (CLAUDE.md, mục Lệnh).`;
  } catch {
    jdk = `không đọc được phiên bản JDK tại JAVA_HOME=${javaHome}.`;
  }
}
lines.push(`- JDK: ${jdk}`);

// Giai đoạn đang làm: giai đoạn đầu tiên (base, rồi gd0…gd5) còn việc chính hoặc cổng kiểm tra chưa đánh dấu.
const phasesDir = join(ROOT, 'docs', 'phases');
if (existsSync(phasesDir)) {
  const phases = readdirSync(phasesDir)
    .filter((d) => (d === 'base' || /^gd\d+$/.test(d)) && existsSync(join(phasesDir, d, 'README.md')))
    .sort((a, b) => phaseOrder(a) - phaseOrder(b))
    .map((d) => parsePhase(d, readFileSync(join(phasesDir, d, 'README.md'), 'utf8')));
  const active = phases.find((p) => p.tasks.some((t) => !t.done) || p.gates.some((g) => !g.done));
  if (active) {
    const done = (list) => `${list.filter((x) => x.done).length}/${list.length}`;
    lines.push(`- Giai đoạn đang làm: ${active.title} — việc chính ${done(active.tasks)}, cổng kiểm tra ${done(active.gates)}; trạng thái: ${truncate(active.status, 110)}`);
    const next = active.tasks.filter((t) => !t.done).slice(0, 3);
    if (next.length) {
      lines.push('- Việc kế tiếp chưa xong:');
      for (const t of next) lines.push(`  • ${truncate(t.text, 130)}`);
    }
  } else if (phases.length) {
    lines.push('- Mọi giai đoạn trong docs/phases đã đánh dấu xong.');
  }
}
lines.push('- Việc nghiệp vụ → skill mep-feature; kiểm chứng → /verify, /modularity; tiến độ → /phase-status. Hướng dẫn bộ công cụ: .claude/CLAUDE.md.');

process.stdout.write(JSON.stringify({
  hookSpecificOutput: { hookEventName: 'SessionStart', additionalContext: lines.join('\n') },
}));

// Thư mục base (nền tảng kỹ thuật) đứng trước gd0.
function phaseOrder(d) {
  return d === 'base' ? -1 : Number(d.slice(2));
}

function parsePhase(dir, text) {
  const sections = {};
  let current = '';
  for (const line of text.split(/\r?\n/)) {
    const heading = /^##\s+(.+)$/.exec(line);
    if (heading) {
      current = heading[1].trim();
      continue;
    }
    const item = /^\s*-\s+\[([ xX])\]\s+(.+)$/.exec(line);
    if (item) (sections[current] ??= []).push({ done: item[1] !== ' ', text: plain(item[2]) });
  }
  return {
    dir,
    title: (/^#\s+(.+)$/m.exec(text)?.[1] ?? dir).trim(),
    status: plain(/\*\*Trạng thái:\*\*\s*(.+)$/m.exec(text)?.[1] ?? '?'),
    tasks: sections['Việc chính'] ?? [],
    gates: sections['Cổng kiểm tra'] ?? [],
  };
}

function plain(markdown) {
  return markdown.replace(/\[([^\]]+)\]\([^)]*\)/g, '$1').replace(/\*\*/g, '').trim();
}

function truncate(s, max) {
  return s.length > max ? `${s.slice(0, max - 1)}…` : s;
}
