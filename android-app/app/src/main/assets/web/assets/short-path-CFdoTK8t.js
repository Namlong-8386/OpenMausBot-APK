function i(t,r){if(!r||!t.startsWith(r))return t;const s=t.slice(r.length);return s===""||s.startsWith("/")||s.startsWith("\\")?`~${s}`:t}export{i as s};
