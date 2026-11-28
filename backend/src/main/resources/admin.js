"use strict";

function formPayload(form) {
    const body = {};
    for (const field of form.elements) {
        if (!field.name) continue;
        if (field.name === "themes") {
            body.themes ??= [];
            if (field.checked) body.themes.push(field.value);
        } else if (field.type === "checkbox") {
            body[field.name] = field.checked;
        } else if (field.type === "number" || field.name === "id") {
            body[field.name] = field.value === "" ? null : Number(field.value);
        } else {
            body[field.name] = field.value;
        }
        if (field.name === "bkCode") {
            body.industryName = field.value ? field.selectedOptions[0].textContent : null;
            if (!field.value) body.bkCode = null;
        }
    }
    return body;
}

async function submitAction(button, endpoint, method, payload, next) {
    const feedback = document.getElementById("feedback");
    button.disabled = true;
    feedback.hidden = false;
    feedback.textContent = "处理中…";
    try {
        const headers = {"X-CSRF-Token": document.querySelector('meta[name="csrf-token"]').content};
        if (payload !== undefined) headers["Content-Type"] = "application/json";
        const response = await fetch(endpoint, {method, headers, body: JSON.stringify(payload)});
        if (response.status === 401) {
            window.location.assign("/admin/login");
            return;
        }
        if (!response.ok) {
            const message = await response.json().catch(() => ({}));
            throw new Error(message.error || "操作失败（" + response.status + "）");
        }
        if (next) window.location.assign(next);
        else window.location.reload();
    } catch (error) {
        feedback.textContent = error.message || "连接失败，请重试";
        feedback.scrollIntoView({block: "nearest"});
        button.disabled = false;
    }
}

document.addEventListener("submit", event => {
    const form = event.target;
    if (!form.dataset.endpoint) return;
    event.preventDefault();
    submitAction(event.submitter || form.querySelector("button"), form.dataset.endpoint,
        form.dataset.method, formPayload(form));
});

document.addEventListener("click", event => {
    const button = event.target.closest("button[data-action]");
    if (!button || button.disabled) return;
    if (button.dataset.confirm && !window.confirm(button.dataset.confirm)) return;
    submitAction(button, button.dataset.action, button.dataset.method || "POST", undefined, button.dataset.done);
});
