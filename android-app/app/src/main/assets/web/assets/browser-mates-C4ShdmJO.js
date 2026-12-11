function o(i,f){const e=i.find(r=>r.id===f)?.browserProfile;return e&&e!=="guest"?i.filter(r=>r.id!==f&&r.browserProfile===e).map(r=>r.id):[]}export{o as b};
