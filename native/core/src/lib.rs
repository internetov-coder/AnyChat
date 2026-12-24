use jni::{objects::{JClass, JDoubleArray, JString}, sys::{jdouble, jdoubleArray, jint}, JNIEnv};
use std::{collections::HashMap, f64::consts::{E, PI}, ptr};

mod http;

#[derive(Debug)]
enum Expr {
    Value(f64), Variable(String), Neg(Box<Expr>),
    Binary(char, Box<Expr>, Box<Expr>), Call(String, Box<Expr>),
}
impl Expr {
    fn evaluate(&self, vars: &HashMap<String, f64>, x: f64) -> f64 {
        match self {
            Expr::Value(value) => *value,
            Expr::Variable(name) => match name.as_str() {
                "x" => x, "pi" => PI, "e" => E, _ => vars.get(name).copied().unwrap_or(f64::NAN),
            },
            Expr::Neg(inner) => -inner.evaluate(vars, x),
            Expr::Binary(op, left, right) => {
                let a = left.evaluate(vars, x);
                let b = right.evaluate(vars, x);
                match op { '+' => a+b, '-' => a-b, '*' => a*b, '/' => a/b, '^' => a.powf(b), _ => f64::NAN }
            }
            Expr::Call(name, arg) => {
                let a = arg.evaluate(vars, x);
                match name.as_str() {
                    "sin" => a.sin(), "cos" => a.cos(), "tan" => a.tan(),
                    "asin" => a.asin(), "acos" => a.acos(), "atan" => a.atan(),
                    "sqrt" => a.sqrt(), "abs" => a.abs(), "exp" => a.exp(), "ln" => a.ln(),
                    "log" | "log10" => a.log10(), "floor" => a.floor(), "ceil" => a.ceil(),
                    "sinh" => a.sinh(), "cosh" => a.cosh(), "tanh" => a.tanh(),
                    _ => f64::NAN,
                }
            }
        }
    }
}

struct Parser<'a> { source: &'a [u8], pos: usize, nodes: usize, allowed: &'a HashMap<String,f64> }

impl<'a> Parser<'a> {
    fn consume_spaces(&mut self) { while self.source.get(self.pos).is_some_and(u8::is_ascii_whitespace) { self.pos += 1; } }
    fn peek(&mut self) -> Option<u8> { self.consume_spaces(); self.source.get(self.pos).copied() }
    fn take(&mut self, expected: u8) -> bool {
        if self.peek() == Some(expected) { self.pos += 1; true } else { false }
    }
    fn expression(&mut self, min_bp: u8, depth: usize) -> Result<Expr, ()> {
        if depth > 32 || self.nodes >= 256 { return Err(()); }
        self.nodes += 1;
        let mut left = if self.take(b'-') {
            Expr::Neg(Box::new(self.expression(5, depth + 1)?))
        } else if self.take(b'+') {
            self.expression(5, depth + 1)?
        } else if self.take(b'(') {
            let expr = self.expression(0, depth + 1)?;
            if !self.take(b')') { return Err(()); }
            expr
        } else {
            self.atom(depth + 1)?
        };
        loop {
            let Some(op) = self.peek() else { break; };
            let (left_bp, right_bp) = match op {
                b'+' | b'-' => (1, 2), b'*' | b'/' => (3, 4), b'^' => (6, 5), _ => break,
            };
            if left_bp < min_bp { break; }
            self.pos += 1;
            let right = self.expression(right_bp, depth + 1)?;
            left = Expr::Binary(op as char, Box::new(left), Box::new(right));
        }
        Ok(left)
    }
    fn atom(&mut self, depth: usize) -> Result<Expr, ()> {
        let start = self.pos;
        let first = self.peek().ok_or(())?;
        let start = start.max(self.pos);
        if first.is_ascii_digit() || first == b'.' {
            while self.source.get(self.pos).is_some_and(|c| c.is_ascii_digit() || *c == b'.') { self.pos += 1; }
            if self.source.get(self.pos).is_some_and(|c| *c == b'e' || *c == b'E') {
                self.pos += 1;
                if self.source.get(self.pos).is_some_and(|c| *c == b'+' || *c == b'-') { self.pos += 1; }
                while self.source.get(self.pos).is_some_and(u8::is_ascii_digit) { self.pos += 1; }
            }
            let value = std::str::from_utf8(&self.source[start..self.pos]).map_err(|_| ())?.parse::<f64>().map_err(|_| ())?;
            return if value.is_finite() { Ok(Expr::Value(value)) } else { Err(()) };
        }
        if !first.is_ascii_alphabetic() { return Err(()); }
        while self.source.get(self.pos).is_some_and(|c| c.is_ascii_alphanumeric() || *c == b'_') { self.pos += 1; }
        let name = std::str::from_utf8(&self.source[start..self.pos]).map_err(|_| ())?.to_string();
        if self.take(b'(') {
            if !["sin","cos","tan","asin","acos","atan","sqrt","abs","exp","ln","log","log10","floor","ceil","sinh","cosh","tanh"].contains(&name.as_str()) { return Err(()); }
            let arg = self.expression(0, depth + 1)?;
            if !self.take(b')') { return Err(()); }
            Ok(Expr::Call(name, Box::new(arg)))
        } else if ["x","pi","e"].contains(&name.as_str()) || self.allowed.contains_key(&name) {
            Ok(Expr::Variable(name))
        } else { Err(()) }
    }
}

fn sample(source: &str, vars: &HashMap<String, f64>, left: f64, right: f64, points: usize) -> Result<Vec<f64>, ()> {
    if source.is_empty() || source.len() > 512 || vars.len() > 12 || !(2..=800).contains(&points)
        || !left.is_finite() || !right.is_finite() || right <= left { return Err(()); }
    let mut parser = Parser { source: source.as_bytes(), pos: 0, nodes: 0, allowed: vars };
    let expr = parser.expression(0, 0)?;
    if parser.peek().is_some() { return Err(()); }
    Ok((0..points).map(|i| {
        let x = left + (right-left) * i as f64 / (points-1) as f64;
        let y = expr.evaluate(vars, x);
        if y.is_finite() { y } else { f64::NAN }
    }).collect())
}

#[no_mangle]
pub extern "system" fn Java_com_anychat_app_nativeui_visualization_NativeMath_sample(
    mut env: JNIEnv, _class: JClass, source: JString, names: JString, values: JDoubleArray,
    left: jdouble, right: jdouble, points: jint,
) -> jdoubleArray {
    let result = (|| -> Result<jdoubleArray, ()> {
        let source: String = env.get_string(&source).map_err(|_| ())?.into();
        let names: String = env.get_string(&names).map_err(|_| ())?.into();
        let count = env.get_array_length(&values).map_err(|_| ())? as usize;
        if count > 12 || names.len() > 192 { return Err(()); }
        let mut coefficients = vec![0.0; count];
        env.get_double_array_region(&values, 0, &mut coefficients).map_err(|_| ())?;
        let identifiers: Vec<&str> = if names.is_empty() { vec![] } else { names.split(',').collect() };
        if identifiers.len() != count || coefficients.iter().any(|x| !x.is_finite()) { return Err(()); }
        let vars: HashMap<String, f64> = identifiers.into_iter().map(str::to_owned).zip(coefficients).collect();
        let output = sample(&source, &vars, left, right, usize::try_from(points).map_err(|_| ())?)?;
        let array = env.new_double_array(output.len() as i32).map_err(|_| ())?;
        env.set_double_array_region(&array, 0, &output).map_err(|_| ())?;
        Ok(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn precedence_and_power() {
        let out = sample("-x^2+2^3^2", &HashMap::new(), 1., 2., 2).unwrap();
        assert_eq!(out, vec![511., 508.]);
    }
    #[test] fn coefficient_and_function() {
        let vars = HashMap::from([("a".to_string(), 2.)]);
        let out = sample("a*sin(x)", &vars, 0., PI/2., 2).unwrap();
        assert!((out[1]-2.).abs() < 1e-9);
    }
    #[test] fn rejects_unrecognized_or_deep_expression() {
        assert!(sample("exec(x)", &HashMap::new(), 0., 1., 2).is_err());
        assert!(sample(&format!("{}x{}", "(".repeat(40), ")".repeat(40)), &HashMap::new(), 0., 1., 2).is_err());
    }
}
