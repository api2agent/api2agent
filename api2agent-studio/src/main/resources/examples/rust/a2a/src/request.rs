use crate::{KEY_HEADER, LIMIT, METHOD, PATH, SAFE_INTEGER};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use chrono::{DateTime, NaiveDate};
use form_urlencoded::byte_serialize;
use reqwest::{
    Method, Url,
    header::{HeaderMap, HeaderName, HeaderValue},
};
use serde_json::{Map, Value};
use std::{env, io, sync::Arc};

const CONFIG: &str = @@REQUEST_TEXT@@;
const PLACEHOLDER: &str = "REPLACE_ME";

pub struct OperationRequest {
    origin: Url,
    pub(super) method: Method,
    config: Value,
    pub(super) headers: HeaderMap,
}

pub struct PreparedRequest {
    pub(super) url: Url,
    pub(super) body: Option<(&'static str, Vec<u8>)>,
}

impl OperationRequest {
    pub fn configure(origin: Url, loopback: bool, check_caller: bool) -> io::Result<(Self, Option<Arc<str>>)> {
        let config: Value = serde_json::from_str(CONFIG).map_err(|_| invalid_configuration())?;
        let sensitive = config["sensitive"] == true;
        let bearer = config["bearer"] == true;
        let https = origin.scheme() == "https";
        if (config["requiresHttps"] == true || !KEY_HEADER.is_empty() || bearer) && !https
            || sensitive && !loopback && !https
        {
            return Err(io::Error::other("This operation requires an HTTPS upstream origin."));
        }
        if sensitive && env::var("AGENT_ALLOW_SENSITIVE_OPERATIONS").as_deref() != Ok("true") {
            return Err(io::Error::other("Set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to run this operation."));
        }
        let method = match METHOD {
            "GET" => Method::GET,
            "HEAD" => Method::HEAD,
            "POST" if sensitive => Method::POST,
            "PUT" if sensitive => Method::PUT,
            "PATCH" if sensitive => Method::PATCH,
            "DELETE" if sensitive => Method::DELETE,
            _ => return Err(invalid_configuration()),
        };
        let mut headers = HeaderMap::new();
        if !KEY_HEADER.is_empty() {
            let key = required_setting("AGENT_UPSTREAM_API_KEY")?;
            if !key.bytes().all(|byte| byte.is_ascii_graphic()) {
                return Err(setting_error("AGENT_UPSTREAM_API_KEY"));
            }
            append_header(&mut headers, KEY_HEADER, &key)?;
        }
        if bearer {
            let token = required_setting("AGENT_UPSTREAM_ACCESS_TOKEN")?;
            if !bearer_token(&token) {
                return Err(setting_error("AGENT_UPSTREAM_ACCESS_TOKEN"));
            }
            append_header(&mut headers, "authorization", &format!("Bearer {token}"))?;
        }
        if let Some(configured_headers) = config.get("headers").and_then(Value::as_object) {
            for (name, rule) in configured_headers {
                let setting = rule["setting"].as_str().ok_or_else(invalid_configuration)?;
                if let Some(value) = setting_value(setting, rule["required"] == true)? {
                    if !value.bytes().all(|byte| byte.is_ascii_graphic())
                        || validated_value(&Value::String(value.clone()), &rule["schema"]).is_none()
                    {
                        return Err(setting_error(setting));
                    }
                    append_header(&mut headers, name, &value)?;
                }
            }
        }
        let caller = if check_caller && (config["callerProtected"] == true || sensitive || bearer || !KEY_HEADER.is_empty()) {
            let token = required_setting("AGENT_ACCESS_TOKEN")?;
            if !(32..=256).contains(&token.len()) || !bearer_token(&token) {
                return Err(setting_error("AGENT_ACCESS_TOKEN"));
            }
            Some(Arc::from(format!("Bearer {token}")))
        } else {
            None
        };
        Ok((Self { origin, method, config, headers }, caller))
    }

    pub fn prepare(
        &self,
        mut arguments: Map<String, Value>,
        path_rules: &Map<String, Value>,
        path_value: impl Fn(&Value, &Value) -> Option<String>,
    ) -> Option<PreparedRequest> {
        let mut path = PATH.to_owned();
        for (name, rule) in path_rules {
            let segment = path_value(&arguments.remove(name)?, rule)?;
            path = path.replace(&format!("{{{name}}}"), &segment);
        }
        let mut query = Vec::new();
        if let Some(rules) = self.config.get("query").and_then(Value::as_object) {
            for (name, rule) in rules {
                let supplied = arguments.remove(name);
                let value = match rule.get("setting") {
                    None => supplied,
                    Some(setting) if supplied.is_none() => {
                        setting_value(setting.as_str()?, rule["required"] == true).ok()?.map(Value::String)
                    }
                    Some(_) => return None,
                };
                match value {
                    Some(value) => append_query(&mut query, name, &validated_value(&value, &rule["schema"])?, rule["explode"] == true)?,
                    None if rule["required"] == true => return None,
                    None => {}
                }
            }
        }
        let body = if let Some(rule) = self.config.get("body") {
            match arguments.remove("body") {
                Some(value) => Some(encode_body(&value, rule)?),
                None if rule["required"] == true => return None,
                None => None,
            }
        } else {
            None
        };
        if !arguments.is_empty() {
            return None;
        }
        let mut url = self.origin.clone();
        url.set_path(&path);
        if !query.is_empty() {
            let encoded = query.join("&");
            if url.as_str().len() + encoded.len() + 1 > LIMIT {
                return None;
            }
            url.set_query(Some(&encoded));
        }
        Some(PreparedRequest { url, body })
    }
}

fn setting_value(name: &str, required: bool) -> io::Result<Option<String>> {
    let value = match env::var(name) {
        Ok(value) => value,
        Err(env::VarError::NotPresent) if !required => return Ok(None),
        Err(env::VarError::NotPresent) => PLACEHOLDER.into(),
        Err(env::VarError::NotUnicode(_)) => return Err(setting_error(name)),
    };
    if value == PLACEHOLDER || !(1..=2048).contains(&value.len()) || value.chars().any(char::is_control) {
        return Err(setting_error(name));
    }
    Ok(Some(value))
}

fn required_setting(name: &str) -> io::Result<String> {
    setting_value(name, true)?.ok_or_else(|| setting_error(name))
}

fn setting_error(name: &str) -> io::Error {
    io::Error::other(format!("Set {name} to the credential required by this operation."))
}

fn invalid_configuration() -> io::Error {
    io::Error::other("Invalid generated REST operation.")
}

fn bearer_token(value: &str) -> bool {
    let token = value.trim_end_matches('=');
    !token.is_empty() && token.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"._~+/-".contains(&byte))
}

fn append_header(headers: &mut HeaderMap, name: &str, value: &str) -> io::Result<()> {
    let name = HeaderName::from_bytes(name.as_bytes()).map_err(|_| invalid_configuration())?;
    if headers.contains_key(&name) {
        return Err(invalid_configuration());
    }
    let mut value = HeaderValue::from_str(value).map_err(|_| invalid_configuration())?;
    value.set_sensitive(true);
    headers.insert(name, value);
    Ok(())
}

fn append_query(query: &mut Vec<String>, name: &str, value: &Value, explode: bool) -> Option<()> {
    let key: String = byte_serialize(name.as_bytes()).collect();
    if let Some(items) = value.as_array() {
        let values = items.iter().map(|item| Some(byte_serialize(item.as_str()?.as_bytes()).collect::<String>()))
            .collect::<Option<Vec<_>>>()?;
        if explode {
            query.extend(values.into_iter().map(|value| format!("{key}={value}")));
        } else {
            query.push(format!("{key}={}", values.join(",")));
        }
    } else {
        let value: String = byte_serialize(value.as_str()?.as_bytes()).collect();
        query.push(format!("{key}={value}"));
    }
    Some(())
}

fn encode_body(value: &Value, rule: &Value) -> Option<(&'static str, Vec<u8>)> {
    let (media, bytes) = match rule["mediaType"].as_str()? {
        "application/json" => ("application/json", serde_json::to_vec(&validated_value(value, &rule["schema"])?).ok()?),
        "application/octet-stream" => {
            let supplied = value.as_str()?;
            let decoded = STANDARD.decode(supplied).ok()?;
            if STANDARD.encode(&decoded) != supplied {
                return None;
            }
            ("application/octet-stream", decoded)
        }
        _ => return None,
    };
    (bytes.len() <= LIMIT).then_some((media, bytes))
}

fn validated_value(value: &Value, schema: &Value) -> Option<Value> {
    let checked = match schema["type"].as_str()? {
        "object" => checked_object(value.as_object()?, schema)?,
        "array" => {
            let entries = value.as_array()?;
            if !within_size(entries.len(), schema, "minItems", "maxItems", 1024) {
                return None;
            }
            Value::Array(entries.iter().map(|item| validated_value(item, &schema["items"])).collect::<Option<_>>()?)
        }
        "string" => {
            let value_string = value.as_str()?;
            if !within_size(value_string.chars().count(), schema, "minLength", "maxLength", LIMIT as u64) {
                return None;
            }
            let valid = match schema["format"].as_str() {
                Some("date-time") => DateTime::parse_from_rfc3339(value_string).is_ok(),
                Some("date") => value_string.len() == 10 && NaiveDate::parse_from_str(value_string, "%Y-%m-%d").is_ok(),
                Some("uri") => Url::parse(value_string).is_ok(),
                None => true,
                _ => false,
            };
            if !valid {
                return None;
            }
            value.clone()
        }
        "integer" => {
            let number = value.as_i64().filter(|number| number.unsigned_abs() <= SAFE_INTEGER)?;
            if schema["format"] == "int32" && i32::try_from(number).is_err() || !within_bounds(number as f64, schema) {
                return None;
            }
            value.clone()
        }
        "number" if within_bounds(value.as_f64()?, schema) => value.clone(),
        "boolean" if value.is_boolean() => value.clone(),
        _ => return None,
    };
    if let Some(allowed) = schema.get("enum").and_then(Value::as_array)
        && !allowed.contains(&checked)
    {
        return None;
    }
    Some(checked)
}

fn checked_object(supplied: &Map<String, Value>, schema: &Value) -> Option<Value> {
    let properties = schema.get("properties").and_then(Value::as_object);
    let mut result = Map::new();
    if let Some(properties) = properties {
        if supplied.keys().any(|name| !properties.contains_key(name)) {
            return None;
        }
        for (name, rule) in properties {
            let required = schema["required"].as_array().is_some_and(|names| names.iter().any(|item| item == name));
            let provided = supplied.get(name);
            let configured = if let Some(setting) = rule["setting"].as_str() {
                if provided.is_some() {
                    return None;
                }
                setting_value(setting, required).ok()?.map(Value::String)
            } else {
                None
            };
            if let Some(value) = provided.or(configured.as_ref()) {
                result.insert(name.clone(), validated_value(value, rule)?);
            } else if required {
                return None;
            }
        }
    } else if !supplied.is_empty() {
        return None;
    }
    Some(Value::Object(result))
}

fn within_size(size: usize, schema: &Value, minimum: &str, maximum: &str, limit: u64) -> bool {
    let minimum = schema[minimum].as_u64().unwrap_or(0);
    let maximum = schema[maximum].as_u64().unwrap_or(limit).min(limit);
    (minimum..=maximum).contains(&(size as u64))
}

fn within_bounds(value: f64, schema: &Value) -> bool {
    value.is_finite() && schema["minimum"].as_f64().is_none_or(|minimum| value >= minimum)
        && schema["maximum"].as_f64().is_none_or(|maximum| value <= maximum)
}
