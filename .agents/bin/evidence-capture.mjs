// 시나리오 JSON대로 화면을 조작해 PNG 캡처, WebM 녹화, API 요청·응답 기록(requests.json)을 outDir에 남긴다.
// 로그인은 refresh 응답만 합성 세션으로 바꿔 끼운다. 이후 API 호출은 증빙 서버(evidence-server)가 실제로 처리한다.
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { createRequire } from "node:module";

const toolsDir = process.env.MATE_EVIDENCE_TOOLS ?? path.join(os.homedir(), ".local/share/mate-evidence-tools");
const { chromium } = createRequire(path.join(toolsDir, "package.json"))("playwright-core");

const scenarioPath = process.argv[2];
if (!scenarioPath) {
  console.error("Usage: .agents/bin/evidence-capture <scenario.json>");
  process.exit(2);
}
const scenario = JSON.parse(fs.readFileSync(scenarioPath, "utf8"));
const outDir = path.resolve(path.dirname(scenarioPath), scenario.outDir ?? "evidence-out");
const baseUrl = scenario.baseUrl ?? "http://localhost:3000";
const viewport = scenario.viewport ?? { width: 1440, height: 900 };
fs.mkdirSync(outDir, { recursive: true });

const browser = await chromium.launch({
  executablePath: process.env.MATE_EVIDENCE_CHROME ?? "/usr/bin/google-chrome",
  headless: true,
});
const context = await browser.newContext({
  viewport,
  locale: "ko-KR",
  timezoneId: "Asia/Seoul",
  recordVideo: scenario.video ? { dir: outDir, size: viewport } : undefined,
});

// 합성 세션: refresh 응답만 대체한다. 토큰 evidence-<accountId>는 증빙 서버만 인정한다.
if (scenario.session) {
  const s = scenario.session;
  await context.route("**/api/v1/auth/token/refresh", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      headers: { "access-control-allow-origin": new URL(baseUrl).origin, "access-control-allow-credentials": "true" },
      body: JSON.stringify({
        isSuccess: true,
        data: {
          accessToken: `evidence-${s.accountId}`,
          tokenType: "Bearer",
          expiresInSeconds: 3600,
          account: { id: s.accountId, email: s.email ?? `evidence-${s.accountId}@example.invalid` },
          companyContext: s.companyContext ?? null,
          companyOnboarding: s.companyOnboarding ?? { status: "COMPLETED", availableActions: [] },
        },
      }),
    }),
  );
}

// 근거용 API 기록: 메서드, 경로, 상태, 응답 본문 앞부분.
const requests = [];
context.on("response", async (response) => {
  const url = new URL(response.url());
  if (!url.pathname.startsWith("/api/")) return;
  let body = "";
  try {
    body = (await response.text()).slice(0, 4000);
  } catch {}
  requests.push({ method: response.request().method(), path: url.pathname + url.search, status: response.status(), body });
});

const page = await context.newPage();
const written = [];
const timeout = scenario.timeoutMs ?? 15000;
for (const step of scenario.steps ?? []) {
  if (step.goto) await page.goto(new URL(step.goto, baseUrl).toString(), { waitUntil: "networkidle", timeout });
  else if (step.click) await page.locator(step.click).first().click({ timeout });
  else if (step.fill) await page.locator(step.fill).first().fill(step.value ?? "", { timeout });
  else if (step.press) await page.keyboard.press(step.press);
  else if (step.waitFor) await page.locator(step.waitFor).first().waitFor({ timeout });
  else if (step.wait) await page.waitForTimeout(step.wait);
  else if (step.screenshot) {
    const file = path.join(outDir, step.screenshot);
    await page.screenshot({ path: file, fullPage: step.fullPage ?? true });
    written.push(file);
  } else throw new Error(`unknown step: ${JSON.stringify(step)}`);
}

const video = page.video();
await context.close();
if (video) {
  const file = path.join(outDir, scenario.videoName ?? "recording.webm");
  fs.renameSync(await video.path(), file);
  written.push(file);
}
await browser.close();
const requestsFile = path.join(outDir, "requests.json");
fs.writeFileSync(requestsFile, JSON.stringify(requests, null, 2));
written.push(requestsFile);
console.log(JSON.stringify({ outDir, files: written }, null, 2));
