use serde_json::{json, Value};

pub fn extract_json_object(raw: &str) -> Result<Value, String> {
    let trimmed = raw.trim();
    if let Ok(v) = serde_json::from_str::<Value>(trimmed) {
        if v.is_object() {
            return Ok(v);
        }
    }
    let start = trimmed.find('{').ok_or_else(|| "No JSON object start found".to_string())?;
    let end = trimmed.rfind('}').ok_or_else(|| "No JSON object end found".to_string())?;
    if end < start {
        return Err("Malformed JSON braces".to_string());
    }
    let slice = &trimmed[start..=end];
    serde_json::from_str::<Value>(slice).map_err(|e| format!("JSON parse error: {}", e))
}

pub fn call_text_llm(
    provider: &str,
    api_key: &str,
    model: &str,
    prompt: &str,
) -> Result<String, String> {
    match provider.to_lowercase().as_str() {
        "gemini" => {
            let mdl = if model.is_empty() { "gemini-2.5-flash" } else { model };
            let url = format!(
                "https://generativelanguage.googleapis.com/v1beta/models/{}:generateContent?key={}",
                mdl, api_key
            );
            let body = json!({
                "contents": [{ "parts": [{ "text": prompt }] }],
                "generationConfig": { "temperature": 0.1 }
            });
            let resp = ureq::post(&url)
                .set("Content-Type", "application/json")
                .send_json(body)
                .map_err(|e| format!("Gemini HTTP error: {}", e))?;
            let val: Value = resp.into_json().map_err(|e| e.to_string())?;
            val["candidates"][0]["content"]["parts"][0]["text"]
                .as_str()
                .map(|s| s.to_string())
                .ok_or_else(|| "Empty Gemini response".to_string())
        }
        "ollama" => {
            let mdl = if model.is_empty() { "llama3.2" } else { model };
            let body = json!({
                "model": mdl,
                "prompt": prompt,
                "stream": false
            });
            let resp = ureq::post("http://127.0.0.1:11434/api/generate")
                .set("Content-Type", "application/json")
                .send_json(body)
                .map_err(|e| format!("Ollama HTTP error: {}", e))?;
            let val: Value = resp.into_json().map_err(|e| e.to_string())?;
            val["response"]
                .as_str()
                .map(|s| s.to_string())
                .ok_or_else(|| "Empty Ollama response".to_string())
        }
        _ => {
            let base = if provider.eq_ignore_ascii_case("groq") {
                "https://api.groq.com/openai/v1/chat/completions"
            } else if provider.eq_ignore_ascii_case("openrouter") {
                "https://openrouter.ai/api/v1/chat/completions"
            } else {
                "https://api.openai.com/v1/chat/completions"
            };
            let mdl = if !model.is_empty() {
                model
            } else if provider.eq_ignore_ascii_case("groq") {
                "openai/gpt-oss-120b"
            } else {
                "gpt-4o-mini"
            };
            let body = json!({
                "model": mdl,
                "temperature": 0.1,
                "messages": [{ "role": "user", "content": prompt }]
            });
            let resp = ureq::post(base)
                .set("Authorization", &format!("Bearer {}", api_key))
                .set("Content-Type", "application/json")
                .send_json(body)
                .map_err(|e| format!("OpenAI-compat HTTP error: {}", e))?;
            let val: Value = resp.into_json().map_err(|e| e.to_string())?;
            val["choices"][0]["message"]["content"]
                .as_str()
                .map(|s| s.to_string())
                .ok_or_else(|| "Empty LLM response".to_string())
        }
    }
}

pub fn call_vision_llm(
    provider: &str,
    api_key: &str,
    model: &str,
    prompt: &str,
    jpeg_base64: &str,
) -> Result<String, String> {
    match provider.to_lowercase().as_str() {
        "gemini" => {
            let mdl = if model.is_empty() { "gemini-2.5-flash" } else { model };
            let url = format!(
                "https://generativelanguage.googleapis.com/v1beta/models/{}:generateContent?key={}",
                mdl, api_key
            );
            let body = json!({
                "contents": [{
                    "parts": [
                        { "text": prompt },
                        { "inline_data": { "mime_type": "image/jpeg", "data": jpeg_base64 } }
                    ]
                }],
                "generationConfig": { "temperature": 0.1 }
            });
            let resp = ureq::post(&url)
                .set("Content-Type", "application/json")
                .send_json(body)
                .map_err(|e| format!("Gemini Vision HTTP error: {}", e))?;
            let val: Value = resp.into_json().map_err(|e| e.to_string())?;
            val["candidates"][0]["content"]["parts"][0]["text"]
                .as_str()
                .map(|s| s.to_string())
                .ok_or_else(|| "Empty Gemini Vision response".to_string())
        }
        _ => {
            let base = if provider.eq_ignore_ascii_case("groq") {
                "https://api.groq.com/openai/v1/chat/completions"
            } else if provider.eq_ignore_ascii_case("openrouter") {
                "https://openrouter.ai/api/v1/chat/completions"
            } else {
                "https://api.openai.com/v1/chat/completions"
            };
            let mdl = if !model.is_empty() {
                model
            } else if provider.eq_ignore_ascii_case("groq") {
                "qwen/qwen3.8-27b"
            } else {
                "gpt-4o-mini"
            };
            let data_uri = format!("data:image/jpeg;base64,{}", jpeg_base64);
            let body = json!({
                "model": mdl,
                "temperature": 0.1,
                "messages": [{
                    "role": "user",
                    "content": [
                        { "type": "text", "text": prompt },
                        { "type": "image_url", "image_url": { "url": data_uri } }
                    ]
                }]
            });
            let resp = ureq::post(base)
                .set("Authorization", &format!("Bearer {}", api_key))
                .set("Content-Type", "application/json")
                .send_json(body)
                .map_err(|e| format!("Vision HTTP error: {}", e))?;
            let val: Value = resp.into_json().map_err(|e| e.to_string())?;
            val["choices"][0]["message"]["content"]
                .as_str()
                .map(|s| s.to_string())
                .ok_or_else(|| "Empty Vision LLM response".to_string())
        }
    }
}
