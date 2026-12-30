// Interactive API playground for the Jawisp quickstart page.

document.addEventListener('DOMContentLoaded', () => {
	const output = document.getElementById('console-output');
	const status = document.getElementById('console-status');

	function show(promise) {
		status.textContent = '…';
		status.className = 'console-status';
		output.textContent = 'Sending request…';

		promise
			.then(async (res) => {
				const text = await res.text();
				let pretty = text;
				try {
					pretty = JSON.stringify(JSON.parse(text), null, 2);
				} catch (_) { /* not JSON, show raw */ }
				status.textContent = res.status + ' ' + res.statusText;
				status.className = 'console-status ' + (res.ok ? 'ok' : 'err');
				output.textContent = pretty;
			})
			.catch((err) => {
				status.textContent = 'error';
				status.className = 'console-status err';
				output.textContent = String(err);
			});
	}

	document.querySelector('[data-action="get-user"]')?.addEventListener('click', () => {
		const id = document.getElementById('user-id').value || '1';
		show(fetch('/api/v1/users/' + encodeURIComponent(id)));
	});

	document.querySelector('[data-action="create-user"]')?.addEventListener('click', () => {
		const body = {
			id: Math.floor(Math.random() * 1000) + 1,
			name: document.getElementById('new-name').value || 'Anonymous',
			age: parseInt(document.getElementById('new-age').value, 10) || 0
		};
		show(fetch('/api/v1/users', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(body)
		}));
	});
});