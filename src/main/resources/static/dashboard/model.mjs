// Financial values are integer paise. Convert to Number only after exact bounds checks.
export const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const keyPattern = /^[A-Za-z0-9._:-]{1,128}$/;
export const tokenPattern = /^[0-9a-f]{64}$/;
const maxOperation = 1_000_000_000_000n;
const maxBalance = 1_000_000_000_000_000n;

export function amountMinor(raw) {
    if (!/^[0-9]{1,13}$/.test(raw)) throw new Error("Enter an integer amount in paise (no decimals or exponents).");
    const n = BigInt(raw);
    if (n < 1n || n > maxOperation) throw new Error("Amount must be between 1 and 1,000,000,000,000 paise.");
    return Number(n);
}

export function money(minor) {
    if ((typeof minor !== "bigint" && !Number.isSafeInteger(minor)) || BigInt(minor) < -maxBalance || BigInt(minor) > maxBalance) {
        return "Unrepresentable amount";
    }
    const n = BigInt(minor), absolute = n < 0n ? -n : n;
    const rupees = new Intl.NumberFormat("en-IN").format(absolute / 100n);
    return `${n < 0n ? "−" : ""}₹${rupees}.${String(absolute % 100n).padStart(2, "0")}`;
}

function uuid(value, label) {
    if (!uuidPattern.test(value)) throw new Error(`Enter a valid ${label} UUID.`);
    return value.toLowerCase();
}

export function operation(kind, values) {
    if (!keyPattern.test(values.key)) throw new Error("Idempotency key must use 1–128 ASCII letters, digits, . _ : or -.");
    let path, body;
    switch (kind) {
        case "transfer":
            path = "/transfers";
            body = {
                sourceAccountId: uuid(values.source, "source account"),
                destinationAccountId: uuid(values.destination, "destination account"),
                currency: "INR", amountMinor: amountMinor(values.amount)
            };
            if (body.sourceAccountId === body.destinationAccountId) throw new Error("Source and destination must differ.");
            break;
        case "fund":
            path = "/admin/funding";
            body = {destinationAccountId: uuid(values.destination, "destination account"), currency: "INR", amountMinor: amountMinor(values.amount)};
            break;
        case "reverse":
            path = "/admin/reversals";
            body = {originalTransactionId: uuid(values.original, "original transaction")};
            break;
        default: throw new Error("Unknown operation.");
    }
    // Capture the exact serialized payload once. Replays cannot read edited form fields.
    return Object.freeze({kind, path, key: values.key, body: JSON.stringify(body)});
}

export function outcomeLabel(result) {
    if (result.status === 201) return result.data?.transactionId ? "Committed" : "Unconfirmed";
    if (result.status === 0 || result.status >= 500) return "Unconfirmed";
    if (result.status === 422 || result.status === 409) return "Rejected / conflict";
    return "Not accepted";
}

export function outcomesMatch(results) {
    const first = results[0];
    if (!first || !first.data || outcomeLabel(first) === "Unconfirmed" || !(first.status === 201 || first.status === 422 || first.status === 409)) return false;
    // Response property ordering is not a semantic difference.
    const canonical = data => {
        if (data === null || typeof data !== "object") return JSON.stringify(data);
        if (Array.isArray(data)) return "[" + data.map(canonical).join(",") + "]";
        return "{" + Object.keys(data).sort().map(k => JSON.stringify(k) + ":" + canonical(data[k])).join(",") + "}";
    };
    return results.every(r => r.status === first.status && canonical(r.data) === canonical(first.data));
}
