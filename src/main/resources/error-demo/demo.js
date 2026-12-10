const api = new URL("../api/demo/", window.location.href);
const validate = new URL("validate", api);
const json = "application/json";
const scenarios = {
    valid: { method: "POST", url: validate, contentType: json, body: '{"email":"alex@example.test"}' },
    validation: { method: "POST", url: validate, contentType: json, body: '{"email":"invalid"}' },
    json: { method: "POST", url: validate, contentType: json, body: '{"email":' },
    missing: { method: "GET", url: new URL("absent", api) },
    method: { method: "GET", url: validate },
    media: { method: "POST", url: validate, contentType: "text/plain", body: "alex@example.test" },
};

const buttons = [...document.querySelectorAll("[data-scenario]")];
const send = document.querySelector("#send");
const request = document.querySelector("#request");
const response = document.querySelector("#response");
const responseHeaders = document.querySelector("#response-headers");
const status = document.querySelector("#status");
let selected = scenarios.validation;

function showRequest() {
    const lines = [selected.method + " " + selected.url.pathname];
    if (selected.contentType) {
        lines.push("Content-Type: " + selected.contentType, "", selected.body);
    }
    request.textContent = lines.join("\n");
    status.textContent = "Ожидание";
    status.removeAttribute("data-result");
    response.textContent = "";
    responseHeaders.textContent = "";
}

async function sendRequest() {
    showRequest();
    send.disabled = true;
    buttons.forEach(button => { button.disabled = true; });
    status.textContent = "Запрос выполняется";
    try {
        const headers = selected.contentType ? { "Content-Type": selected.contentType } : {};
        const result = await fetch(selected.url, { method: selected.method, headers, body: selected.body });
        const body = await result.text();
        status.textContent = "HTTP " + result.status;
        status.dataset.result = result.ok ? "success" : "error";
        responseHeaders.textContent = ["Content-Type", "Allow", "Accept"]
            .filter(name => result.headers.has(name))
            .map(name => name + ": " + result.headers.get(name))
            .join(" · ");
        try {
            response.textContent = JSON.stringify(JSON.parse(body), null, 2);
        } catch {
            response.textContent = body || "Пустое тело ответа";
        }
    } catch {
        status.textContent = "Ошибка соединения";
        status.dataset.result = "error";
        response.textContent = "Не удалось получить ответ от локального сервиса.";
    } finally {
        send.disabled = false;
        buttons.forEach(button => { button.disabled = false; });
    }
}

buttons.forEach(button => {
    button.addEventListener("click", () => {
        selected = scenarios[button.dataset.scenario];
        buttons.forEach(scenario => scenario.setAttribute("aria-pressed", String(scenario === button)));
        showRequest();
    });
});
send.addEventListener("click", sendRequest);
sendRequest();
