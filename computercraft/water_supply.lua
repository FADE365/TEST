-- FADE365 Water Supply V2
-- CC:Tweaked + two independent AE2 Fluid P2P pairs.
-- A: Water Provider -> P2P IN -> P2P OUT -> wired modem
-- B: wired modem -> P2P IN -> P2P OUT -> Boiler Valve (INPUT)
-- Optional args: source name, target name, maximum mB per call.
-- Dedicated water-only Water Provider required.

local args = {...}
local source = args[1] or "ae2:cable_bus_1"
local target = args[2] or "ae2:cable_bus_2"
local limit = tonumber(args[3]) or 100000000
assert(source ~= target, "Source and target must differ")
assert(limit >= 1 and limit <= 2147483647 and limit % 1 == 0,
    "Invalid transfer limit")

local total, calls, lastMoved, maxGap = 0, 0, 0, 0
local lastCall = nil
local status = "STARTING"

local function checkSource()
    local ok, tanks = pcall(peripheral.call, source, "tanks")
    if not ok or type(tanks) ~= "table" then
        status = "SOURCE OFFLINE"
        return false
    end
    local water = false
    for _, tank in pairs(tanks) do
        if tank.amount and tank.amount > 0 then
            if tank.name ~= "minecraft:water" then
                status = "WRONG FLUID"
                return false
            end
            water = true
        end
    end
    if not water then status = "WAITING FOR WATER" end
    return water
end

local function pump()
    local verified = false
    while true do
        if not verified then verified = checkSource() end
        if verified then
            -- pushFluid runs on the server thread and yields while it is
            -- scheduled. Do not add a sleep or a tank query after every call.
            -- The unfiltered transfer form worked in the physical tank test.
            local ok, moved = pcall(peripheral.call, source, "pushFluid",
                target, limit)
            if ok and type(moved) == "number" then
                local now = os.clock()
                if lastCall then
                    maxGap = math.max(maxGap, now - lastCall)
                end
                lastCall = now
                calls = calls + 1
                lastMoved = moved
                total = total + moved
                status = moved > 0 and "PUMPING" or "READY / NO FLOW"
            else
                status = "TRANSFER ERROR"
                lastMoved = 0
                verified = false
                sleep(0.1)
            end
        else
            lastMoved = 0
            sleep(0.1)
        end
    end
end

local function display()
    local lastTime = os.clock()
    while true do
        sleep(1)
        local now = os.clock()
        local elapsed = math.max(0.05, now - lastTime)
        local rate = math.floor(total / elapsed / 20)
        local callRate = math.floor(calls / elapsed + 0.5)
        local gap = math.floor(maxGap * 20 + 0.5)
        total, calls, maxGap = 0, 0, 0
        lastTime = now

        term.clear()
        term.setCursorPos(1, 1)
        print("FADE365 WATER SUPPLY V2")
        print("-----------------------")
        print("Status: " .. status)
        print("Flow: " .. rate .. " mB/t")
        print("Last: " .. lastMoved .. " mB")
        print("Limit: " .. limit .. " mB/call")
        print("Calls/s: " .. callRate)
        print("Max gap: " .. gap .. " ticks")
        print("")
        print("From: " .. source)
        print("To:   " .. target)
    end
end

parallel.waitForAny(pump, display)
