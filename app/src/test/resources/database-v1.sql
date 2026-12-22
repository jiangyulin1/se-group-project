-- Legacy schema from PR #12 (caa33cc), before model_profiles was added.
CREATE TABLE sessions (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, state TEXT NOT NULL, activeSubAgentCount INTEGER NOT NULL, pendingApprovalId TEXT, updatedAt INTEGER NOT NULL);
CREATE INDEX index_sessions_updatedAt ON sessions(updatedAt);
CREATE TABLE chat_messages (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, mentionsJson TEXT NOT NULL, loadedSkillsJson TEXT NOT NULL, subAgentTracesJson TEXT NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(sessionId) REFERENCES sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE);
CREATE INDEX index_chat_messages_sessionId_createdAt ON chat_messages(sessionId, createdAt);
CREATE TABLE audit_snapshots (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL, toolName TEXT NOT NULL, targetEntity TEXT NOT NULL, riskLevel TEXT NOT NULL, beforeStateJson TEXT NOT NULL, afterStateJson TEXT, rollbackActionJson TEXT, status TEXT NOT NULL, createdAt INTEGER NOT NULL);
CREATE INDEX index_audit_snapshots_sessionId ON audit_snapshots(sessionId);
CREATE INDEX index_audit_snapshots_status ON audit_snapshots(status);
CREATE INDEX index_audit_snapshots_createdAt ON audit_snapshots(createdAt);
CREATE TABLE skills (id TEXT NOT NULL PRIMARY KEY, slashCmd TEXT NOT NULL, title TEXT NOT NULL, triggerSummary TEXT NOT NULL, markdownBody TEXT NOT NULL, allowedToolsJson TEXT NOT NULL, isBuiltin INTEGER NOT NULL, enabled INTEGER NOT NULL);
CREATE INDEX index_skills_slashCmd ON skills(slashCmd);
CREATE INDEX index_skills_enabled ON skills(enabled);
CREATE TABLE tool_decision_cache (cacheKey TEXT NOT NULL PRIMARY KEY, intentHash TEXT NOT NULL, contextSignature TEXT NOT NULL, toolPlanSummary TEXT NOT NULL, hitCount INTEGER NOT NULL, expiresAt INTEGER NOT NULL);
CREATE INDEX index_tool_decision_cache_expiresAt ON tool_decision_cache(expiresAt);
CREATE TABLE approval_records (approvalId TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL, riskLevel TEXT NOT NULL, foreground INTEGER NOT NULL, previewTitle TEXT NOT NULL, previewDetail TEXT NOT NULL, decision TEXT, createdAt INTEGER NOT NULL, resolvedAt INTEGER, FOREIGN KEY(sessionId) REFERENCES sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE);
CREATE INDEX index_approval_records_sessionId ON approval_records(sessionId);
CREATE INDEX index_approval_records_createdAt ON approval_records(createdAt);
CREATE INDEX index_approval_records_decision ON approval_records(decision);
