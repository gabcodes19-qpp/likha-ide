-- Hello Plugin for Likha (manifest example).
-- Runtime hooks for declarative contributions are tracked on the public roadmap; the manifest
-- in plugin.json is already validated and discovered by PluginRegistry.
local HelloPlugin = {}

function HelloPlugin.say(name)
  return "Kumusta, " .. (name or "Likha") .. "!"
end

function HelloPlugin.status()
  return { id = "hello-plugin", version = "1.0.0" }
end

return HelloPlugin
