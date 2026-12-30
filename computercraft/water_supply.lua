-- FADE365 Water Supply (CC:Tweaked + AE2 Fluid P2P)
-- A: Water Provider -> P2P IN -> P2P OUT -> wired modem
-- B: wired modem -> P2P IN -> P2P OUT -> Boiler Valve (INPUT)
-- Use a dedicated water-only source. The direct P2P-to-P2P transfer was tested.
-- Optional arguments: source, target, maximum mB per call.

local args = {...}
local source = args[1] or "ae2:cable_bus_1"
local target = args[2] or "ae2:cable_bus_2"
local limit = tonumber(args[3]) or 40000000
assert(source ~= target, "Source and target must differ")
assert(limit >= 1 and limit <= 2147483647 and limit % 1 == 0,
    "Invalid transfer limit")

local total = 0
local lastTime = os.clock()
local lastMoved = 0
local status = "STARTING"
local sourceWasWater = false

while true do
    -- Check the source fluid on startup and once per reporting interval.
    if not sourceWasWater then
        local ok, tanks = pcall(peripheral.call, source, "tanks")
        if ok and type(tanks) == "table" then
            local water = false
            local other = false
            for _, tank in pairs(tanks) do
                if tank.name == "minecraft:water" then
                    water = true
                elseif tank.amount and tank.amount > 0 then
                    other = true
                end
            end
            sourceWasWater = water and not other
            if not sourceWasWater then
                status = other and "WRONG FLUID" or "WAITING FOR WATER"
            end
        else
            status = "SOURCE OFFLINE"
        end
    end

    if sourceWasWater then
        -- This is the exact unfiltered transfer form that worked in the tank test.
        local ok, moved = pcall(peripheral.call, source, "pushFluid", target, limit)
        if ok and type(moved) == "number" then
            lastMoved = moved
            total = total + moved
            status = moved > 0 and "PUMPING" or "READY / NO FLOW"
        else
            lastMoved = 0
            status = "TRANSFER ERROR"
            sourceWasWater = false
        end
    else
        lastMoved = 0
    end

    local elapsed = os.clock() - lastTime
    if elapsed >= 1 then
        term.clear()
        term.setCursorPos(1, 1)
        print("FADE365 WATER SUPPLY")
        print("--------------------")
        print("Status: " .. status)
        print("Flow: " .. math.floor(total / elapsed / 20) .. " mB/t")
        print("Last: " .. lastMoved .. " mB")
        print("Limit: " .. limit .. " mB/call")
        print("")
        print("From: " .. source)
        print("To:   " .. target)
        total = 0
        lastTime = os.clock()
        sourceWasWater = false
    end
    sleep(0.05)
end
