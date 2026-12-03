# Revisão de segurança e melhorias para iOS (Fable, 3/12/2026)

Somente leitura; os testes não foram rodados porque não há node_modules. Os achados 1 e 2 foram conferidos de novo no código.

## Segurança

### Alto
1. **Custo de IA sem cota nem plano.** `apps/api/src/modules/recognition/recognition.http.ts:9-21` limita só a 40/min (texto) e 15/min (imagem) por usuário. Em `recognition.service.ts:27-36` o cliente controla `ocrConfidence` e `allowAi` e pode forçar a IA sempre; o modelo padrão é caro (`config.ts:65`). **Correção:** IA só para Pro, verificada no servidor, cota diária em tabela, teto global de gasto e um modelo mais barato.
2. **Rate limit contornável e força bruta no login.** `app.ts:24` (`trustProxy: true`) e `app.ts:61` (chave `req.ip`) permitem trocar `X-Forwarded-For` a cada tentativa. O login (`account.http.ts:13`, 10/min) é limitado só por IP, e cada scrypt de ~32 MB (`lib/crypto.ts:7`) também serve para derrubar a API. **Correção:** `trustProxy` só com os proxies reais, limite por e-mail e bloqueio progressivo.

### Médio
3. **O solver é síncrono e bloqueia o event loop** (`optimization/solver.ts:29`, `localSearchDelta` em `:234` não tem deadline). **Correção:** `worker_threads` com fila.
4. **Limite de paradas com condição de corrida.** Em `routes.service.ts:173-174` a contagem e a inserção ficam fora de transação, e por aí o limite Free de 15 vazaria. **Correção:** transação com `SELECT … FOR UPDATE`.
5. **Exclusão de conta incompleta no modo Supabase.** O JWT continua válido e existem duas instâncias de `AuthService` (`app.ts:53` e `account.http.ts:20`). Depois de reiniciar, `ensureExternalUser` (`auth.ts:127-148`) recria o perfil.
6. **E-mail não verificado com índice único por e-mail** (`supabase.ts:28-33`, `auth.ts:141-145`, `schema.ts:44`). Alguém pode bloquear a conta da vítima se "Confirm email" estiver desligado no Supabase.
7. **Sincronização offline** (`routes.service.ts:473-525`): aceita eventos em rota concluída, `occurredAt` não tem limite, eventos antigos sobrescrevem estados novos e a PK do evento é global.

### Baixo
8. TLS do banco sem validar o certificado (`db/client.ts:35-42`).
9. Criptografia AES-GCM correta, mas sem AAD nem rotação de chave; endereço e coordenadas ficam em claro.
10. Retenção: CEP, cidade e nome da rota continuam guardados; o IndexedDB do web guarda PII sem expiração.
11. Injeção de prompt com o texto do OCR (`anthropic.ts:32`, `gemini.ts:50`, `openai.ts:27`), e `labelSchema.ts` não limita o tamanho dos campos.
12. PII em logs: posição do motorista em `geo.http.ts:27`, corpos de erro de provedores em `lib/http.ts`.
13. CSP permissiva (`app.ts:39-42`).
14. `DELETE /api/me` não pede reautenticação, e `EMAIL_TAKEN` permite enumerar contas.

Sem problemas: SQL parametrizado, sem SSRF, filtros por `orgId`/`userId` (não há IDOR), CSRF por cabeçalho, nenhum segredo no cliente, RLS nas 10 tabelas.

## Melhorias para iOS e freemium
1. Tabelas `subscriptions` e `usage_daily`, ambas com RLS.
2. `/api/me` passa a devolver `plan`, `limits` e `usage`.
3. Limites aplicados no servidor (paradas, rotas/dia, recálculo, perfis, IA, histórico), com o erro `PLAN_LIMIT` abrindo o paywall.
4. App Store Server Notifications v2 em `POST /api/billing/apple/notifications`, com o JWS validado até a Apple Root CA G3, mais `POST /api/billing/apple/sync` e `appAccountToken = users.id`.
5. Sincronização idempotente por `(route_id, id)`, com última escrita vencendo por `occurredAt` e resposta por evento.
6. Sign in with Apple via `signInWithIdToken` do Supabase, tokens no Keychain e revogação do token da Apple ao excluir a conta.
7. No aparelho: Vision OCR, parser portado para Swift, MapKit e outbox em SwiftData. O solver fica no servidor.
8. Rotas em `/api/v1` e OpenAPI gerado dos schemas zod.
9. Desempenho: solver em worker, matriz em blocos paralela, updates em lote. OSRM, Valhalla e Nominatim públicos não servem para uso comercial, e o estado em memória prende a API a uma única instância.
