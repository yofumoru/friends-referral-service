'use strict';
const $ = id => document.getElementById(id);
const show = (id, yes) => { $(id).hidden = !yes; };
function element(tag, text, style) {
    const node = document.createElement(tag);
    node.textContent = text;
    if (style) node.className = style;
    return node;
}
const demo = location.pathname.startsWith('/demo/');
const refs = new URLSearchParams(location.search).getAll('ref');
let user, loginMode = false, tab = 'friends', timer, busy = false;
let data = {};
show('errors', demo);

function notify(text) {
    clearTimeout(timer);
    $('message').textContent = text;
    show('message', true);
    timer = setTimeout(() => show('message', false), 5500);
}
function report(text) {
    if ($('guest').hidden) return notify(text);
    $('authError').textContent = text;
    show('authError', true);
}
function record(method, path, status, body, result) {
    const item = document.createElement('details');
    const summary = element('summary', '');
    summary.append(element('strong', status || 'Сбой', status >= 400 ? 'bad' : ''),
        '  ' + method + ' ' + path + ' · ' + new Date().toLocaleTimeString('ru'));
    const format = value => JSON.stringify(value, (key, val) =>
        ['password', 'token'].includes(key) ? '••••' : val, 2);
    item.append(summary, element('pre', (body ? 'Запрос\n' + format(body) + '\n\n' : '') +
        'Ответ\n' + (result == null ? 'Без тела' : format(result))));
    $('events').prepend(item);
    if ($('events').children.length > 40) $('events').lastChild.remove();
}
$('journal').onclick = () => $('log').showModal();
$('clear').onclick = () => $('events').replaceChildren();
$('close').onclick = () => $('log').close();

async function api(path, method = 'GET', body, optional = false) {
    const headers = {};
    if (method !== 'GET') {
        const csrf = await api('/auth/csrf');
        headers[csrf.headerName] = csrf.token;
    }
    if (body) headers['Content-Type'] = 'application/json';
    let response;
    try {
        response = await fetch('/api' + path, { method, headers, body: JSON.stringify(body), cache: 'no-store' });
    } catch {
        record(method, '/api' + path, 0, body, 'Нет соединения');
        throw new Error('Сервер недоступен. Проверьте запуск приложения.');
    }
    const raw = await response.text();
    let value;
    try { value = raw ? JSON.parse(raw) : null; } catch { value = 'Ответ не в формате JSON'; }
    record(method, '/api' + path, response.status, body, value);
    if (response.ok) return value;
    if (response.status === 401 && optional) return null;
    const register = path.startsWith('/auth/register');
    const errors = {
        400: register ? 'Проверьте почту, пароль и код приглашения.' : 'Проверьте ID. Нельзя добавить себя.',
        401: path === '/auth/login' ? 'Неверная почта или пароль.' : 'Сессия истекла. Войдите снова.',
        403: 'Сессия изменилась. Обновите страницу.',
        404: 'Пользователь или заявка не найдены.',
        409: register ? 'Такая почта уже зарегистрирована. Откройте «Вход».' :
            'Проверьте список друзей и встречные заявки. Возможно, связь уже существует.'
    };
    if (response.status === 401 && path !== '/auth/login') reset();
    throw new Error(errors[response.status] || 'Ошибка ' + response.status + '. Подробности в журнале API.');
}

async function run(action) {
    if (busy) return;
    busy = true;
    show('authError', false);
    document.querySelectorAll('main button').forEach(button => button.disabled = true);
    try { await action(); } catch (error) { report(error.message); }
    finally {
        busy = false;
        document.querySelectorAll('main button').forEach(button => button.disabled = false);
    }
}
function mode(login) {
    loginMode = login;
    $('signin').classList.toggle('active', login);
    $('signup').classList.toggle('active', !login);
    $('formTitle').textContent = login ? 'Вход в аккаунт' : $('code').value ? 'Вы получили приглашение' : 'Создать аккаунт';
    $('password').autocomplete = login ? 'current-password' : 'new-password';
    $('submit').textContent = login ? 'Войти' : 'Зарегистрироваться';
    show('codeLabel', !login);
    $('code').disabled = login;
    show('authError', false);
}
$('signup').onclick = () => mode(false);
$('signin').onclick = () => mode(true);
function guest() {
    show('home', false);
    show('guest', true);
    show('context', !!user);
    show('back', !!user);
    $('context').textContent = user ? 'Сейчас вы вошли как ' + user.email +
        '. После регистрации откроется новый аккаунт. Для двух сессий используйте приватное окно.' : '';
    mode(false);
}
function reset() {
    user = null;
    data = {};
    tab = 'friends';
    $('events').replaceChildren();
    $('account').reset();
    $('code').required = false;
    $('recipient').value = '';
    $('myCode').value = $('url').value = '';
    $('items').replaceChildren();
    $('openInvite').removeAttribute('href');
    show('share', false);
    show('issue', true);
    $('hint').textContent = 'необязательно';
    guest();
}
function cleanUrl() {
    $('code').required = false;
    history.replaceState(null, '', demo ? '/demo/index.html' : '/register');
    $('code').value = '';
    $('hint').textContent = 'необязательно';
}
$('account').onsubmit = event => {
    event.preventDefault();
    run(async () => {
        const credentials = {email: $('email').value.trim(), password: $('password').value};
        if (!credentials.password.trim()) throw new Error('Введите пароль.');
        const creating = !loginMode;
        if (creating) {
            const code = $('code').value.trim();
            const query = code ? '?ref=' + encodeURIComponent(code) : '';
            await api('/auth/register' + query, 'POST', credentials);
            cleanUrl();
            mode(true);
        }
        try {
            user = await api('/auth/login', 'POST', credentials);
        } catch (error) {
            if (creating) throw new Error('Аккаунт создан. Войдите с указанным паролем.');
            throw error;
        } finally { $('password').value = ''; }
        cleanUrl();
        await dashboard();
        notify(creating ? 'Аккаунт создан. Вы вошли в систему.' : 'Вы вошли в систему.');
    });
};
$('back').onclick = () => run(async () => { cleanUrl(); $('account').reset(); await dashboard(); });
$('logout').onclick = () => run(async () => {
    await verifyUser();
    await api('/auth/logout', 'POST');
    reset();
    mode(true);
});
async function verifyUser() {
    const actual = await api('/auth/me');
    if (actual.id !== user.id) {
        reset();
        throw new Error('В другой вкладке сменился аккаунт. Обновите страницу.');
    }
}
async function dashboard() {
    show('guest', false);
    show('home', true);
    $('who').textContent = user.email;
    $('initial').textContent = user.email[0].toUpperCase();
    $('userId').textContent = 'ID ' + user.id + ' · Скопировать';
    await refresh();
}
const names = { friends:'Друзья', incoming:'Заявки', invited:'Приглашённые' };
const empty = {
    friends:['Друзей пока нет', 'Отправьте заявку по ID или выберите человека из приглашённых.'],
    incoming:['Нет входящих заявок', 'Новые заявки появятся здесь после обновления.'],
    invited:['Пока никто не присоединился', 'Получите личную ссылку и поделитесь ею с другом.']
};
async function refresh() {
    await verifyUser();
    const [friends, incoming, invited] = await Promise.all([
        api('/friends'), api('/friend-requests/incoming'), api('/referrals/invited')
    ]);
    data = {friends, incoming, invited};
    render();
}
$('refresh').onclick = () => run(refresh);
for (const name of Object.keys(names)) $(name).onclick = () => run(async () => { tab = name; await refresh(); });

function action(label, style, handler) {
    const button = element('button', label, style);
    button.onclick = () => run(handler);
    return button;
}
function render() {
    for (const [key, name] of Object.entries(names)) {
        $(key).classList.toggle('active', key === tab);
        $(key).textContent = name + ' · ' + data[key].length;
    }
    const list = $('items');
    list.replaceChildren();
    if (!data[tab].length) {
        const box = element('div', '', 'empty');
        box.append(element('div', tab === 'incoming' ? '↙' : '+', 'avatar'),
            element('h3', empty[tab][0]), element('p', empty[tab][1]));
        list.append(box);
    }
    for (const entry of data[tab]) {
        const row = element('div', '', 'entry row');
        const id = entry.senderId ?? entry.id;
        const email = entry.email || data.invited.find(person => person.id === id)?.email;
        const info = element('div', email || 'Пользователь ' + id, 'grow');
        info.append(element('small', 'ID ' + id + (entry.invitedAt ? ' · ' +
            new Date(entry.invitedAt).toLocaleString('ru') : '')));
        row.append(element('span', email ? email[0].toUpperCase() : '#', 'avatar'), info);
        if (tab === 'incoming') {
            row.append(action('Принять', 'light', () => decide(entry.id, 'accept')),
                action('Отклонить', 'danger', () => decide(entry.id, 'reject')));
        } else if (tab === 'friends') {
            row.append(action('Удалить', 'danger', () => removeFriend(entry)));
        } else if (data.friends.some(person => person.id === id)) {
            row.append(element('small', 'В друзьях'));
        } else if (data.incoming.some(request => request.senderId === id)) {
            row.append(element('small', 'Есть входящая заявка'));
        } else row.append(action('Добавить', 'light', () => send(id)));
        list.append(row);
    }
}
async function send(recipientId) {
    await verifyUser();
    const request = await api('/friend-requests', 'POST', {recipientId});
    $('recipient').value = '';
    notify('Заявка №' + request.id + ' ожидает ответа пользователя ' + recipientId);
    await refresh();
}
$('send').onsubmit = event => { event.preventDefault(); run(() => send(Number($('recipient').value))); };
async function decide(id, decision) {
    await verifyUser();
    await api('/friend-requests/' + id + '/' + decision, 'POST');
    if (decision === 'accept') tab = 'friends';
    await refresh();
    notify(decision === 'accept' ? 'Теперь вы друзья' : 'Заявка отклонена');
}
async function removeFriend(person) {
    const dialog = $('confirm');
    $('removeText').textContent = person.email + ' исчезнет из списка друзей. История приглашений сохранится.';
    dialog.returnValue = '';
    const closed = new Promise(resolve => dialog.addEventListener('close', resolve, {once:true}));
    dialog.showModal();
    await closed;
    if (dialog.returnValue !== 'yes') return;
    await verifyUser();
    await api('/friends/' + person.id, 'DELETE');
    await refresh();
    notify('Дружеская связь удалена');
}
$('issue').onclick = () => run(async () => {
    await verifyUser();
    const {code, link} = await api('/referrals/code', 'POST');
    $('myCode').value = code;
    $('url').value = link;
    $('openInvite').href = link;
    show('issue', false);
    show('share', true);
});
async function copy(value, field) {
    try { await navigator.clipboard.writeText(value); notify('Скопировано'); }
    catch {
        if (field) field.select();
        notify(field ? 'Используйте копирование выделенного текста' : 'Ваш ID — ' + value);
    }
}
$('copyCode').onclick = () => copy($('myCode').value, $('myCode'));
$('copyLink').onclick = () => copy($('url').value, $('url'));
$('userId').onclick = () => copy(String(user.id));

run(async () => {
    guest();
    if (refs.length === 1 && refs[0].trim() && refs[0].length <= 128) {
        $('code').value = refs[0];
        $('hint').textContent = 'из ссылки';
        mode(false);
    }
    user = await api('/auth/me', 'GET', undefined, true);
    if (user && !refs.length) await dashboard();
    else guest();
    if (refs.length && !$('code').value) {
        $('code').required = true;
        $('hint').textContent = 'требуется';
        report('Ссылка повреждена. Введите один корректный код или откройте /register без параметров.');
    }
});
