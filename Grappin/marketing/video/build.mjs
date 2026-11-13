// Generates landscape/index.html and shorts/index.html (static HTML + one paused GSAP timeline each).
// Run: node build.mjs   (no network, no telemetry; pure string templating)
// Grid: ~105.5 BPM (beat = 0.5687 s), anchored on the drop at t = 3.00 s. Scene starts and key hits are on beats.
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const AMBER = "#FFB547", NAVY = "#1D2B6B", GROUND = "#0B0D14", INK = "#F2F3F7", MUTED = "#9AA0B4";

// ---------- beat grid ----------
const BEAT = 60 / 105.5; // track is ~105.5 BPM; grid anchored on the drop at t = 3.00 s
const bt = (n) => 3 + n * BEAT; // time of beat n (n=0 is the drop)

// ---------- per-format configuration ----------
const FORMATS = {
  landscape: {
    dir: "landscape", W: 1920, H: 1080, dur: 30,
    C: [1350, 540], maxW: 930, maxH: 880, aH: 940,
    hSize: 88, subSize: 42,
    txt: { left: 96, width: 760, top: 0, bottom: 0, center: true },
    // scene starts (beats) and lengths
    seams: [0, 3, bt(8), bt(16), bt(26), bt(34), bt(40), 30],
    step: {
      s2: { A: 0.3, punch: 2 * BEAT, hi: [[3 * BEAT, 5 * BEAT], [6 * BEAT, null]] },
      s3: { A: 0.3, punch: 2 * BEAT, hi: [[3 * BEAT, 5 * BEAT], [6 * BEAT, null]] },
      s4: { A: 0.3, punch: 2 * BEAT, hi: [[3 * BEAT, null]], swap: 6 * BEAT },
      s5: { enter: 0.3, hi: [[2 * BEAT, null]], swap: 4 * BEAT, hi2: [[5.5 * BEAT, null]] },
    },
  },
  shorts: {
    dir: "shorts", W: 1080, H: 1920, dur: 20,
    C: [540, 1000], maxW: 1000, maxH: 1060, aH: 1060,
    hSize: 84, subSize: 44,
    txt: { left: 60, width: 960, top: 190, center: false },
    seams: [0, 3, bt(6), bt(11), bt(16), bt(20), bt(24), 20],
    step: {
      s2: { A: 0.1, punch: 2 * BEAT, hi: [[1.8, 2.3], [4 * BEAT, null]] },
      s3: { A: 0, punch: BEAT, hi: [[1.3, 1.9], [2.0, null]] },
      s4: { enter: 0.1, hi: [[0.75, null]], swap: 2.5 * BEAT },
      s5: { enter: 0.1, hi: [[0.5, null]], swap: 1.0, hi2: [[1.5, null]] },
    },
  },
};

// ---------- real screen regions (source pixel coordinates; sources are 1080 wide) ----------
const SCR = {
  links: { src: "assets/screens/links-dark.png", h: 2400 },
  downloads: { src: "assets/screens/downloads-dark.png", h: 2400 },
  player: { src: "assets/screens/player-dark.png", h: 2400 },
  fullplayer: { src: "assets/screens/fullplayer-dark.png", h: 2400 },
  guard: { src: "assets/screens/guard-dark.png", h: 2400 },
  space: { src: "assets/screens/space-dark.png", h: 3600 },
};
// per format: [sy, sh] crop and highlight rects [x, y, w, h] in source px
const REG = {
  landscape: {
    links: { sy: 1340, sh: 1010, hi: [[40, 1372, 1000, 720], [55, 2185, 970, 148]] },
    downloads: { sy: 335, sh: 1175, hi: [[20, 358, 1040, 62], [210, 1098, 650, 52]] },
    player: { sy: 185, sh: 1000, hi: [[20, 626, 1040, 172]] },
    fullplayer: { sy: 640, sh: 1100, hi: [] },
    guard: { sy: 590, sh: 625, hi: [[80, 880, 710, 135]] },
    space: { sy: 1760, sh: 1110, hi: [[45, 2728, 990, 144]] },
  },
  shorts: {
    links: { sy: 1340, sh: 1010, hi: [[40, 1372, 1000, 720], [55, 2185, 970, 148]] },
    downloads: { sy: 500, sh: 1010, hi: [[20, 375, 1040, 62], [210, 1098, 650, 52]] },
    player: { sy: 185, sh: 1000, hi: [[20, 626, 1040, 172]] },
    fullplayer: { sy: 660, sh: 1000, hi: [] },
    guard: { sy: 590, sh: 625, hi: [[80, 880, 710, 135]] },
    space: { sy: 1760, sh: 1110, hi: [[45, 2728, 990, 144]] },
  },
};
// shorts: downloads crop starts below the stats line, so its first highlight moves to the group header area
REG.shorts.downloads.hi = [[20, 780, 1040, 60], [210, 1098, 650, 52]];

const SEAM_KIND = ["whip", "blur", "dip", "zoom", "flood", "iris"]; // seam i between scene i and i+1

const r2 = (n) => Math.round(n * 1000) / 1000;

function words(text, accentClass = "acc") {
  // *word* marks accent words
  return text
    .split(" ")
    .map((w) => {
      const a = w.startsWith("*");
      const t = w.replace(/\*/g, "");
      return `<span class="w${a ? " " + accentClass : ""}">${t}</span>`;
    })
    .join(" ");
}

function build(name) {
  const F = FORMATS[name];
  const R = REG[name];
  const V = name === "shorts";
  const [Cx, Cy] = F.C;
  const js = [];
  const html = [];
  const seen = {};
  const T = (sel, from, to, t) => { if (seen[sel]) to = { ...to, immediateRender: false }; seen[sel] = 1; js.push(`tl.fromTo(${JSON.stringify(sel)}, ${JSON.stringify(from)}, ${JSON.stringify(to)}, ${t});`); };
  const TO = (sel, to, t) => js.push(`tl.to(${JSON.stringify(sel)}, ${JSON.stringify(to)}, ${t});`);
  const S = F.seams; // [0, s2, s3, s4, s5, s6, s7, end]
  const ids = ["s1", "s2", "s3", "s4", "s5", "s6", "s7"];

  // scene clip length = until next seam + overlap for the transition
  const overlap = (i) => (i === 5 ? 0.5 : i === 2 ? 0 : 0.3);
  S.forEach((v, n) => { S[n] = r2(v); });
  function sceneOpen(i, extraClass = "") {
    const start = S[i];
    const end = i < 6 ? S[i + 1] + overlap(i) : S[7];
    html.push(`<div id="${ids[i]}" class="clip scene ${extraClass}" data-start="${start}" data-duration="${r2(end - start)}" data-track-index="${i + 1}" data-track-kind="graphics"><div class="wrap" id="${ids[i]}w">`);
  }
  const sceneClose = () => html.push(`</div></div>`);

  // ---- transitions ----
  function inTrans(i) {
    const p = ids[i] + "w", t0 = S[i];
    if (i === 0) return;
    const kind = SEAM_KIND[i - 1];
    if (kind === "whip") T("#" + p, { x: V ? 220 : 380, opacity: 0, filter: "blur(18px)" }, { x: 0, opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power3.out" }, t0);
    if (kind === "blur") T("#" + p, { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.2, ease: "power2.out" }, t0);
    if (kind === "dip") T("#" + p, { scale: 1.05, opacity: 1 }, { scale: 1, duration: 0.5, ease: "power3.out" }, t0);
    if (kind === "zoom") T("#" + p, { scale: 0.9, opacity: 0, filter: "blur(12px)" }, { scale: 1, opacity: 1, filter: "blur(0px)", duration: 0.45, ease: "power3.out" }, t0);
    if (kind === "flood") T("#" + p, { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power2.out" }, t0 + 0.05);
    if (kind === "iris") T("#" + p, { clipPath: "circle(0% at 50% 50%)" }, { clipPath: "circle(80% at 50% 50%)", duration: 0.45, ease: "power3.inOut" }, t0);
  }
  function outTrans(i) {
    const p = ids[i] + "w", t0 = S[i + 1];
    const kind = SEAM_KIND[i];
    if (kind === "whip") TO("#" + p, { x: V ? -220 : -380, opacity: 0, filter: "blur(18px)", duration: 0.3, ease: "power3.in" }, r2(t0 - 0.1));
    if (kind === "blur") TO("#" + p, { opacity: 0, filter: "blur(8px)", duration: 0.2, ease: "power2.in" }, r2(t0 - 0.1));
    if (kind === "dip") TO("#" + p, { filter: "brightness(0.6)", duration: 0.1, ease: "none" }, r2(t0 - 0.1));
    if (kind === "zoom") { js.push(`gsap.set(${JSON.stringify("#" + p)}, { transformOrigin: "${Cx}px ${Cy}px" });`); TO("#" + p, { scale: 1.5, opacity: 0, filter: "blur(14px)", duration: 0.35, ease: "power3.in" }, r2(t0 - 0.15)); }
    if (kind === "flood") TO("#" + p, { opacity: 0, filter: "blur(8px)", duration: 0.2, ease: "power2.in" }, r2(t0 - 0.25));
  }

  // ---- background (one persistent ground; flood changes it) ----
  html.push(`<div id="bg" class="clip bg" data-start="0" data-duration="${F.dur}" data-track-index="0" data-track-kind="graphics"><div id="glowA" class="glow gA"></div><div id="glowB" class="glow gB"></div></div>`);

  // ---- feature scene builder (real screens: establish -> punch in -> highlight) ----
  function feature(i, cfg) {
    const id = ids[i], T0 = S[i], st = F.step[id];
    sceneOpen(i);
    // halo behind product
    html.push(`<div class="halo" style="left:${Cx - 560}px;top:${Cy - 560}px"></div>`);
    // text block
    const tx = F.txt;
    const tstyle = V
      ? `left:${tx.left}px;top:${tx.top}px;width:${tx.width}px;`
      : `left:${tx.left}px;top:0;bottom:0;width:${tx.width}px;display:flex;flex-direction:column;justify-content:center;`;
    html.push(`<div id="${id}t" class="txt" style="${tstyle}"><h2 class="hl" id="${id}h" style="font-size:${F.hSize}px">${words(cfg.head)}</h2><p class="sub" id="${id}s" style="font-size:${F.subSize}px">${cfg.sub}</p></div>`);
    T(`#${id}h .w`, { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.18, ease: "power4.out", stagger: 0.08 }, r2(T0 + 0.1));
    T(`#${id}s`, { opacity: 0, filter: "blur(6px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power2.out" }, r2(T0 + (V ? 0.35 : 0.8)));

    const steps = cfg.steps; // [{scr, hi:[idx...]}...]
    let prev = null; // previous visible element id
    steps.forEach((s, si) => {
      const reg = R[s.scr], scr = SCR[s.scr];
      const k = Math.min(F.maxW / 1080, F.maxH / reg.sh);
      const w = 1080 * k, h = reg.sh * k;
      const left = Cx - w / 2, top = Cy - h / 2;
      const bid = `${id}B${si}`;
      html.push(`<div id="${bid}" class="card" style="left:${r2(left)}px;top:${r2(top)}px;width:${r2(w)}px;height:${r2(h)}px"><img src="${scr.src}" alt="" style="left:0;top:${r2(-reg.sy * k)}px;width:${r2(w)}px;height:${r2(scr.h * k)}px">`);
      const his = reg.hi;
      his.forEach((hr, hj) => {
        html.push(`<div id="${bid}H${hj}" class="hi" style="left:${r2(hr[0] * k)}px;top:${r2((hr[1] - reg.sy) * k)}px;width:${r2(hr[2] * k)}px;height:${r2(hr[3] * k)}px"></div>`);
      });
      html.push(`</div>`);
      const timing = si === 0 ? st : { ...st, enter: null };
      if (si === 0) {
        if (cfg.useA) {
          // establishing phone, then cross-zoom into the crop
          const kA = F.aH / scr.h, aW = 1080 * kA, aL = Cx - aW / 2, aT = Cy - F.aH / 2;
          const ox = 540 * kA, oy = (reg.sy + reg.sh / 2) * kA;
          const ax = aL + ox, ay = aT + oy;
          const sc = k / kA;
          html.push(`<div id="${id}A" class="phone" style="left:${r2(aL)}px;top:${r2(aT)}px;width:${r2(aW)}px;height:${r2(F.aH)}px;border-radius:${r2(60 * kA)}px"><img src="${scr.src}" alt=""></div>`);
          T(`#${id}A`, { y: 70, opacity: 0, scale: 1, x: 0, transformOrigin: `${r2(ox)}px ${r2(oy)}px` }, { y: 0, opacity: 1, duration: 0.35, ease: "power3.out" }, r2(T0 + st.A));
          const tp = r2(T0 + st.punch);
          T(`#${id}A`, { scale: 1, x: 0, y: 0, filter: "blur(0px)" }, { scale: r2(sc), x: r2(Cx - ax), y: r2(Cy - ay), filter: "blur(6px)", duration: 0.5, ease: "power2.inOut", immediateRender: false }, tp);
          TO(`#${id}A`, { opacity: 0, duration: 0.2, ease: "power1.in" }, r2(tp + 0.3));
          T(`#${bid}`, { scale: r2(1 / sc), x: r2(ax - Cx), y: r2(ay - Cy), opacity: 0 }, { scale: 1, x: 0, y: 0, opacity: 1, duration: 0.5, ease: "power2.inOut" }, tp);
        } else {
          T(`#${bid}`, { y: 70, opacity: 0, filter: "blur(10px)" }, { y: 0, opacity: 1, filter: "blur(0px)", duration: 0.5, ease: "power3.out" }, r2(T0 + st.enter));
        }
      } else {
        // swap: previous card leaves (blur out, slight push), this one lands
        const ts = r2(T0 + st.swap);
        TO(`#${prev}`, { scale: 1.1, opacity: 0, filter: "blur(10px)", duration: 0.3, ease: "power3.in" }, r2(ts - 0.05));
        T(`#${bid}`, { scale: 0.92, opacity: 0, filter: "blur(10px)" }, { scale: 1, opacity: 1, filter: "blur(0px)", duration: 0.5, ease: "power3.out" }, r2(ts + 0.1));
        if (cfg.swapSub) {
          TO(`#${id}s`, { opacity: 0, filter: "blur(6px)", duration: 0.15 }, r2(ts - 0.05));
          js.push(`tl.call(() => { document.getElementById(${JSON.stringify(id + "s")}).textContent = ${JSON.stringify(cfg.swapSub)}; }, null, ${r2(ts + 0.1)});`);
          T(`#${id}s`, { opacity: 0, filter: "blur(6px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3 }, r2(ts + 0.12));
        }
      }
      // highlights for this step
      const hiTimes = si === 0 ? st.hi : st.hi2 || [];
      const base = si === 0 ? 0 : st.swap + 0.1;
      hiTimes.forEach((ht, hj) => {
        const hid = `${bid}H${hj}`;
        T(`#${hid}`, { opacity: 0, scale: 1.06 }, { opacity: 1, scale: 1, duration: 0.35, ease: "power3.out" }, r2(T0 + ht[0]));
        if (ht[1]) TO(`#${hid}`, { opacity: 0, duration: 0.25, ease: "power2.in" }, r2(T0 + ht[1]));
      });
      prev = bid;
    });
    sceneClose();
  }

  // ---------------- S1 hook ----------------
  {
    sceneOpen(0);
    const L = !V;
    const logoSize = L ? 260 : 250;
    const logoStyle = L ? `left:150px;top:${540 - 130}px` : `left:60px;top:230px`;
    html.push(`<img id="s1logo" class="logo" src="assets/logo.png" alt="Grappin logo" style="${logoStyle};width:${logoSize}px;height:${logoSize}px;border-radius:${Math.round(logoSize * 0.22)}px">`);
    const hs = L ? 112 : 148;
    const tstyle = L ? `left:490px;top:0;bottom:0;width:1330px;display:flex;flex-direction:column;justify-content:center;` : `left:60px;top:560px;width:960px;`;
    html.push(`<div id="s1t" class="txt" style="${tstyle}"><h1 class="hl hero" id="s1a" style="font-size:${hs}px">${words("Grab anything.")}</h1><h1 class="hl hero amber" id="s1b" style="font-size:${hs}px">${words("Download everything.")}</h1></div>`);
    sceneClose();
    T("#s1logo", { scale: 0.55, rotate: -14, x: L ? -80 : 0, y: L ? 0 : -60, filter: "blur(10px)" }, { scale: 1, rotate: 0, x: 0, y: 0, filter: "blur(0px)", duration: 0.6, ease: "back.out(1.5)" }, 0);
    T("#s1a .w", { opacity: 0, filter: "blur(10px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.18, ease: "power4.out", stagger: 0.1 }, 0);
    T("#s1b .w", { opacity: 0, filter: "blur(10px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.18, ease: "power4.out", stagger: 0.1 }, r2(3 - 2 * BEAT));
    outTrans(0);
  }

  // ---------------- S2..S5 ----------------
  feature(1, { head: "Paste a *link.*", sub: "Grappin finds every file.", useA: true, steps: [{ scr: "links" }] });
  feature(2, { head: "Fast. *Parallel.*", sub: "Resumes where it left off.", useA: true, steps: [{ scr: "downloads" }] });
  feature(3, { head: "Your *media* player.", sub: "Music and videos, built in.", useA: !V, steps: [{ scr: "player" }, { scr: "fullplayer" }] });
  feature(4, { head: "Never fills *your phone.*", sub: V ? "Free up to 7.1 GB." : "Free up to 7.1 GB in one tap.", useA: false, steps: [{ scr: "guard" }, { scr: "space" }] });
  for (const i of [1, 2, 3, 4]) { inTrans(i); outTrans(i); }

  // ---------------- S6 proof ----------------
  {
    const T0 = S[5];
    sceneOpen(5, "amberScene");
    const chips = ["FTP", "SFTP", "ZIP", "7z", "RAR"];
    if (!V) {
      html.push(`<div id="s6chips" class="chips" style="left:96px;top:120px;width:1728px">${chips.map((c, n) => `<span class="chip" id="s6c${n}" style="font-size:50px;padding:12px 28px">${c}</span>`).join('<span class="dot">&middot;</span>')}</div>`);
      html.push(`<div id="s6t" class="txt" style="left:96px;top:420px;width:800px"><h2 class="hl dark" id="s6h" style="font-size:96px">${words("Dark mode. *5 languages.*", "accDark")}</h2></div>`);
      const pw = 418, ph = 930, top = 75;
      html.push(`<div id="s6p0" class="phone" style="left:958px;top:${top + 15}px;width:${pw}px;height:${ph}px;border-radius:52px"><img src="assets/screens/downloads-dark.png" alt=""></div>`);
      html.push(`<div id="s6p1" class="phone" style="left:1406px;top:${top + 15}px;width:${pw}px;height:${ph}px;border-radius:52px"><img src="assets/screens/downloads-light.png" alt=""></div>`);
    } else {
      html.push(`<div id="s6chips" class="chips" style="left:60px;top:200px;width:960px;flex-wrap:wrap">${chips.map((c, n) => `<span class="chip" id="s6c${n}" style="font-size:54px;padding:12px 26px">${c}</span>`).join("")}</div>`);
      html.push(`<div id="s6t" class="txt" style="left:60px;top:470px;width:960px"><h2 class="hl dark" id="s6h" style="font-size:84px">${words("Dark mode. *5 languages.*", "accDark")}</h2></div>`);
      const pw = 360, ph = 800, top = 690;
      html.push(`<div id="s6p0" class="phone" style="left:${540 - pw - 12}px;top:${top}px;width:${pw}px;height:${ph}px;border-radius:40px"><img src="assets/screens/downloads-dark.png" alt=""></div>`);
      html.push(`<div id="s6p1" class="phone" style="left:${540 + 12}px;top:${top}px;width:${pw}px;height:${ph}px;border-radius:40px"><img src="assets/screens/downloads-light.png" alt=""></div>`);
    }
    sceneClose();
    inTrans(5);
    T("#s6chips .chip", { opacity: 0, y: 30, scale: 0.92 }, { opacity: 1, y: 0, scale: 1, duration: 0.35, ease: "power3.out", stagger: 0.1 }, r2(T0 + 0.25));
    T("#s6h .w", { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.18, ease: "power4.out", stagger: 0.1 }, r2(T0 + (V ? 1.0 : 1.2)));
    T("#s6p0", { y: 90, opacity: 0 }, { y: 0, opacity: 1, duration: 0.55, ease: "expo.out" }, r2(T0 + (V ? 1.1 : 1.3)));
    T("#s6p1", { y: 90, opacity: 0 }, { y: 0, opacity: 1, duration: 0.55, ease: "expo.out" }, r2(T0 + (V ? 1.25 : 1.45)));
    // flood the ground to amber across the seam
    const fT = r2(T0 - 0.15);
    TO("#bg", { backgroundColor: AMBER, duration: 0.4, ease: "power2.inOut" }, fT);
    TO("#glowA, #glowB", { opacity: 0, duration: 0.4, ease: "power2.inOut" }, fT);
  }

  // ---------------- S7 end card ----------------
  {
    const T0 = S[6];
    sceneOpen(6, "endScene");
    html.push(`<div class="endbg"></div>`);
    const L = !V;
    const ls = L ? 220 : 200, ws = L ? 168 : 132;
    const topY = L ? 190 : 330;
    html.push(`<div id="s7lock" class="lock" style="left:0;top:${topY}px;width:${F.W}px"><img id="s7logo" class="logo" src="assets/logo.png" alt="Grappin logo" style="position:relative;width:${ls}px;height:${ls}px;border-radius:${Math.round(ls * 0.22)}px"><div id="s7word" class="word" style="font-size:${ws}px;margin-left:${L ? 40 : 28}px">Grappin</div></div>`);
    const cy = L ? 520 : 640;
    html.push(`<div id="s7cta" class="cta" style="left:0;top:${cy}px;width:${F.W}px;font-size:${L ? 56 : 54}px">Free &middot; No ads &middot; Android 11+</div>`);
    html.push(`<div id="s7gh" class="gh" style="left:0;top:${cy + (L ? 100 : 100)}px;width:${F.W}px;font-size:${L ? 50 : 48}px">github.com/Nic69Han/Grappin</div>`);
    html.push(`<div id="s7by" class="by" style="left:0;top:${cy + (L ? 200 : 200)}px;width:${F.W}px;font-size:${L ? 32 : 34}px">by NiChaN</div>`);
    sceneClose();
    inTrans(6);
    T("#s7logo", { scale: 0.5, rotate: -16, opacity: 0 }, { scale: 1, rotate: 0, opacity: 1, duration: 0.55, ease: "back.out(1.5)" }, r2(T0 + 0.25));
    T("#s7word", { clipPath: "inset(0 100% 0 0)", opacity: 1 }, { clipPath: "inset(0 0% 0 0)", duration: 0.45, ease: "power3.out" }, r2(T0 + (V ? 0.5 : 0.55)));
    T("#s7cta", { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power2.out" }, r2(T0 + (V ? 0.7 : 0.8)));
    T("#s7gh", { opacity: 0, filter: "blur(8px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power2.out" }, r2(T0 + (V ? 0.85 : 1.0)));
    T("#s7by", { opacity: 0, filter: "blur(6px)" }, { opacity: 1, filter: "blur(0px)", duration: 0.3, ease: "power2.out" }, r2(T0 + (V ? 1.0 : 1.2)));
  }

  const css = `
@font-face { font-family: "Figtree"; src: url("assets/fonts/figtree.ttf") format("truetype"); font-weight: 300 900; font-style: normal; }
:root { --amber: ${AMBER}; --navy: ${NAVY}; --ground: ${GROUND}; --ink: ${INK}; --muted: ${MUTED}; --card: #14161E; }
* { margin: 0; padding: 0; box-sizing: border-box; }
html, body { width: ${F.W}px; height: ${F.H}px; overflow: hidden; background: var(--ground); }
body { font-family: "Figtree", sans-serif; color: var(--ink); }
#root { position: relative; width: ${F.W}px; height: ${F.H}px; overflow: hidden; background: var(--ground); }
.bg { position: absolute; left: 0; top: 0; width: ${F.W}px; height: ${F.H}px; background: var(--ground); }
.glow { position: absolute; left: 0; top: 0; width: 100%; height: 100%; }
.gA { background: radial-gradient(circle at ${V ? "50% 52%" : "70% 50%"}, rgba(255,181,71,0.20), rgba(255,181,71,0) 52%); }
.gB { background: radial-gradient(circle at ${V ? "10% 6%" : "6% 4%"}, rgba(29,43,107,0.55), rgba(29,43,107,0) 55%); }
.scene { position: absolute; left: 0; top: 0; width: ${F.W}px; height: ${F.H}px; }
.wrap { position: absolute; left: 0; top: 0; width: 100%; height: 100%; }
.halo { position: absolute; width: 1120px; height: 1120px; border-radius: 50%; background: radial-gradient(circle, rgba(255,181,71,0.16), rgba(255,181,71,0) 62%); }
.txt { position: absolute; }
.hl { font-weight: 800; line-height: 1.04; letter-spacing: -0.025em; color: var(--ink); }
.hl .w { display: inline-block; }
.hl .acc { color: var(--amber); }
.hl.dark { color: #0B0D14; }
.hl.dark .accDark { color: var(--navy); }
.hero.amber { color: var(--amber); }
.sub { margin-top: 22px; font-weight: 500; color: var(--muted); line-height: 1.2; }
.phone, .card { position: absolute; overflow: hidden; background: var(--card); box-shadow: 0 40px 110px rgba(0,0,0,0.55), 0 0 0 2px rgba(255,255,255,0.07); }
.phone img { position: absolute; left: 0; top: 0; width: 100%; height: 100%; display: block; }
.card { border-radius: 38px; }
.card img { position: absolute; display: block; }
.hi { position: absolute; border: 5px solid var(--amber); border-radius: 22px; box-shadow: 0 0 0 2px rgba(11,13,20,0.35); opacity: 0; }
.logo { position: absolute; display: block; box-shadow: 0 24px 70px rgba(0,0,0,0.5); }
.chips { position: absolute; display: flex; align-items: center; gap: ${V ? 16 : 22}px; justify-content: ${V ? "flex-start" : "flex-start"}; }
.chip { display: inline-block; padding: 14px 34px; border-radius: 999px; background: var(--navy); color: var(--amber); font-weight: 800; letter-spacing: -0.01em; }
.dot { display: none; }
.amberScene { }
.endbg { position: absolute; left: 0; top: 0; width: 100%; height: 100%; background: radial-gradient(circle at 50% 42%, rgba(255,181,71,0.22), rgba(255,181,71,0) 55%), ${GROUND}; }
.lock { position: absolute; display: flex; align-items: center; justify-content: center; }
.lock .logo { position: relative; }
.word { font-weight: 800; letter-spacing: -0.03em; color: var(--ink); line-height: 1; }
.cta, .gh, .by { position: absolute; text-align: center; }
.cta { font-weight: 700; color: var(--ink); }
.gh { font-weight: 700; color: var(--amber); }
.by { font-weight: 500; color: var(--muted); }
`;

  const out = `<!doctype html>
<html lang="en" data-resolution="${V ? "portrait" : "landscape"}">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=${F.W}, height=${F.H}" />
    <script src="assets/gsap.min.js"></script>
    <style>${css}</style>
  </head>
  <body>
    <!-- Timing grid: ~105.5 BPM (beat 0.5687 s), anchored on the drop at 3.00 s. Scene starts: ${S.slice(0, 7).join(", ")} s (all on beats). -->
    <div id="root" data-composition-id="main" data-start="0" data-duration="${F.dur}" data-fps="30" data-width="${F.W}" data-height="${F.H}">
${html.join("\n")}
      <audio id="music" src="assets/music-${V ? '9x16' : '16x9'}.mp3" data-start="0" data-duration="${F.dur}" data-volume="1"></audio>
    </div>
    <script>
      window.__timelines = window.__timelines || {};
      const tl = gsap.timeline({ paused: true });
      ${js.join("\n      ")}
      window.__timelines["main"] = tl;
    </script>
  </body>
</html>
`;
  fs.writeFileSync(path.join(ROOT, F.dir, "index.html"), out);
  console.log("wrote", F.dir + "/index.html", out.length, "bytes");
}

build("landscape");
build("shorts");
