"use strict";

const byId = id => document.getElementById(id);
const node = (tag, text, className) => {
  const el = document.createElement(tag);
  if (text != null) el.textContent = text;
  if (className) el.className = className;
  return el;
};
const tones = {
  "已起草": "blue", "已实现且已验收": "green", "已验收": "green", "已批准": "green",
  "部分已审": "blue", "部分放行": "blue", "已放行待回执": "blue", "进行中": "blue",
  "待裁决": "amber", "待定位": "amber", "待补文档": "amber", "检测失败": "red",
  "裁决待复核": "red", "已驳回": "red", "回执待复核": "red", "已阻塞": "red"
};
const badge = label => node("span", label, "badge " + (tones[label] || "neutral"));
const named = item => {
  const span = node("span");
  span.append(node("span", item.id, "id"), node("strong", item.title));
  return span;
};
const link = (path, label) => {
  const a = node("a", label || path.split("/").pop());
  a.href = "../" + path.split("/").map(encodeURIComponent).join("/");
  a.target = "_blank";
  a.rel = "noopener";
  a.title = path;
  return a;
};
function links(entries) {
  const span = node("span");
  for (const entry of entries) span.append(link(entry.path, entry.label));
  return span.childElementCount ? span : node("span", "—", "muted");
}

function start(data) {
  byId("brand").textContent = data.project;
  const date = new Date(data.generatedAt);
  byId("stamp").textContent = "最近检测　" + date.toLocaleString("zh-CN", { hour12: false });
  byId("gate").textContent = data.gate;
  byId("gate").className = "gate " + (tones[data.gate] || "neutral");
  byId("summary").textContent = data.summary;
  if (data.approvalPresent) byId("summary").append("　", link(data.approvalPath, "查看裁决记录"));
  if (data.issues.length) {
    byId("issues").hidden = false;
    byId("issues").open = true;
    byId("issues-title").textContent = "待处理问题 · " + data.issues.length;
    byId("issues-list").append(...data.issues.map(s => node("li", s)));
    byId("summary").classList.add("alert");
  }
  const metrics = [
    ["模块通过验收", data.modules, row => row.status === "已实现且已验收"],
    ["需求通过验收", data.requirements, row => row.status === "已验收"],
    ["设计裁决通过", data.decisions, row => row.status === "已批准"],
    ["设计文档已起草", data.documents, row => row.present]
  ];
  for (const [label, all, predicate] of metrics) {
    const count = all.filter(predicate).length;
    const metric = node("div", null, "stat");
    const value = node("div", count, "stat-value");
    value.append(node("small", "/ " + all.length));
    const meter = node("div", null, "meter");
    const bar = node("i");
    bar.style.width = (all.length ? 100 * count / all.length : 0) + "%";
    meter.append(bar);
    metric.append(node("div", label, "stat-label"), value, meter);
    byId("stats").append(metric);
  }
  const views = {
    modules: {title: "模块进度", cols: ["模块", "阶段 / 依赖", "验收项", "状态", "记录"], cells: r => {
      const state = node("span");
      state.append(badge(r.status), node("div", r.detail, "detail"));
      const refs = r.receiptPresent ? [{path: r.receipt, label: "回执"}] : [];
      if (r.approvalRecord) refs.push({path: r.approvalRecord, label: "原裁决"});
      for (const e of r.evidence) refs.push({path: e.path, label: e.path.split("/").pop()});
      return [named(r), [r.phase, ...r.dependsOn].join(" / "), r.acceptances.join(" · "), state, links(refs)];
    }},
    requirements: {title: "需求与验收", cols: ["需求", "所属模块", "验收项", "状态", "文档定位"], cells: r =>
      [named(r), r.module, r.acceptance, badge(r.status), links(r.sources.map(p => ({path:p})))]},
    decisions: {title: "设计裁决", cols: ["裁决项", "范围", "状态"], cells: r =>
      [named(r), r.scope, badge(r.status)]},
    documents: {title: "设计文档", cols: ["文档", "仓库相对路径", "状态"], cells: r =>
      [r.present ? link(r.path, r.title) : node("strong", r.title), r.path, badge(r.status)]}
  };
  let current = "modules";
  function render() {
    const view = views[current];
    const needle = byId("search").value.trim().toLowerCase();
    const rows = data[current].filter(row => {
      const phase = row.phase || data.modules.find(m => m.id === row.module)?.phase;
      return (!byId("status").value || row.status === byId("status").value)
        && (byId("phase-label").hidden || !byId("phase").value || phase === byId("phase").value)
        && (!needle || JSON.stringify(row).toLowerCase().includes(needle));
    });
    byId("count").textContent = rows.length + " / " + data[current].length + " 条";
    if (!rows.length) {
      byId("rows").replaceChildren(node("p", data[current].length ? "没有符合筛选条件的记录。" : "当前快照没有记录。", "empty"));
      return;
    }
    const table = node("table");
    const head = table.createTHead().insertRow();
    for (const h of view.cols) {
      const th = node("th", h);
      th.scope = "col";
      head.append(th);
    }
    const body = table.createTBody();
    for (const item of rows) {
      const row = body.insertRow();
      view.cells(item).forEach((value, i) => {
        const cell = row.insertCell();
        cell.dataset.label = view.cols[i];
        cell.append(value);
      });
    }
    byId("rows").replaceChildren(table);
  }
  function options(select, title, values) {
    select.replaceChildren(new Option(title, ""), ...[...new Set(values)].map(v => new Option(v, v)));
  }
  function openView(key) {
    current = key;
    for (const btn of byId("tabs").children) btn.setAttribute("aria-pressed", String(btn.dataset.view === key));
    options(byId("status"), "全部状态", data[current].map(r => r.status));
    options(byId("phase"), "全部阶段", data.modules.map(r => r.phase));
    byId("phase-label").hidden = !["modules", "requirements"].includes(current);
    byId("search").value = "";
    render();
  }
  for (const [key, view] of Object.entries(views)) {
    const btn = node("button", view.title);
    btn.type = "button";
    btn.dataset.view = key;
    btn.onclick = () => openView(key);
    byId("tabs").append(btn);
  }
  byId("search").addEventListener("input", render);
  byId("status").addEventListener("change", render);
  byId("phase").addEventListener("change", render);
  openView(current);
}
try {
  start(window.MAILUO_PROGRESS);
} catch (error) {
  byId("gate").textContent = "检测失败";
  byId("gate").className = "gate red";
  byId("summary").classList.add("alert");
  byId("summary").textContent = "快照无法读取。请运行「update-progress.cmd」，查看命令窗口提示并刷新本页。";
  console.error(error);
}
